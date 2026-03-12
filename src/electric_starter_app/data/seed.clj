(ns electric-starter-app.data.seed
  (:require [datomic.api :as d]
            [eacl.datomic.impl :as impl :refer [Relationship]]
            [eacl.datomic.schema :as schema]
            [eacl.core :as eacl]
            [clojure.tools.logging :as log]
            [electric-starter-app.eacl :as authz :refer [->user ->account ->server ->team ->platform ->vpc]]))

(declare install-schema+fixtures!)

(comment
  ; Run this do to seed DB:
  ; you have to run (dev/-main) first to start conn via mount.
  (do
    (require '[electric-starter-app.data.config :as data.config :refer [conn]])

    (comment
      ; if you want to inspect DB:
      (d/db conn)
      (d/q '[:find (pull ?e [*])
             :where
             [?e :db/ident]]
        (d/db conn)))

    (install-schema+fixtures! conn)))

;; --- Multi-path EACL Schema ---
;; server.view has 4 paths: account->admin, team->admin, vpc->admin, shared_admin
;; This exercises cursor-tree with multiple divergent arrow paths through different intermediates.

(def eacl-schema-dsl
  "definition user {}

   definition platform {
     relation super_admin: user
   }

   definition account {
     relation owner: user
     relation platform: platform

     permission admin = owner + platform->super_admin
   }

   definition team {
     relation account: account
     relation leader: user

     permission admin = account->admin + leader
   }

   definition vpc {
     relation account: account
     relation shared_admin: user

     permission admin = account->admin + shared_admin
   }

   definition server {
     relation account: account
     relation team: team
     relation vpc: vpc
     relation shared_admin: user

     permission view = account->admin + team->admin + vpc->admin + shared_admin
     permission admin = account->admin + shared_admin
   }")

(def basic-schema
  [{:db/ident       :server/name
    :db/doc         "Just to add some real data into the mix."
    :db/cardinality :db.cardinality/one
    :db/valueType   :db.type/string
    :db/index       true}

   {:db/ident       :user/account
    :db/cardinality :db.cardinality/many
    :db/valueType   :db.type/ref
    :db/index       true}

   {:db/ident       :server/account
    :db/cardinality :db.cardinality/one
    :db/valueType   :db.type/ref
    :db/index       true}

   {:db/ident       :team/name
    :db/cardinality :db.cardinality/one
    :db/valueType   :db.type/string
    :db/index       true}

   {:db/ident       :vpc/name
    :db/cardinality :db.cardinality/one
    :db/valueType   :db.type/string
    :db/index       true}])

(defn install-schema+fixtures!
  "Installs multi-path schema (4 divergent paths for server.view) and seeds:
  - 1 platform, 1 super-user, 2 test users
  - 500 accounts, each with 1 owner
  - 2000 teams (4 per account), each with 1 leader
  - 1000 VPCs (2 per account), each with 1 shared_admin
  - ~375k servers (750 per account), each linked to account + team + vpc
  - 100 servers with direct shared_admin (user-level direct relation)
  Total: ~375,100 servers (under 380k limit for in-memory Datomic)"
  [conn]
  (let [acl (eacl.datomic.core/make-client conn {:entity->object-id (fn [ent] (:eacl/id ent))
                                                  :object-id->ident  (fn [obj-id] [:eacl/id obj-id])})]
    ;; Schema
    @(d/transact conn basic-schema)
    @(d/transact conn schema/v6-schema)
    (eacl/write-schema! acl eacl-schema-dsl)

    ;; Platform + super-user + test users
    @(d/transact conn [{:db/id    "platform"
                        :db/ident :test/platform
                        :eacl/id  "platform"}
                       {:db/id    "super-user"
                        :db/ident :user/super-user
                        :eacl/id  "super-user"}
                       {:db/id    "user-1"
                        :db/ident :test/user1
                        :eacl/id  "user-1"}
                       {:db/id    "user-2"
                        :db/ident :test/user2
                        :eacl/id  "user-2"}
                       (impl/Relationship (->user "super-user") :super_admin (->platform "platform"))])

    ;; Seed accounts, teams, VPCs, servers in batches
    (let [num-accounts     500
          teams-per-acct   4
          vpcs-per-acct    2
          servers-per-acct 750
          account-uuids    (repeatedly num-accounts d/squuid)]
      (doseq [[n account-uuid] (map-indexed vector account-uuids)]
        (when (zero? (mod n 50))
          (prn 'transacting n 'of num-accounts))
        (let [account-tempid (d/tempid :db.part/user)
              owner-tempid   (d/tempid :db.part/user)
              owner-uuid     (d/squuid)

              ;; Create teams for this account
              team-data (for [t (range teams-per-acct)]
                          (let [team-tempid   (d/tempid :db.part/user)
                                leader-tempid (d/tempid :db.part/user)
                                team-uuid     (d/squuid)
                                leader-uuid   (d/squuid)]
                            {:team-tempid  team-tempid
                             :leader-tempid leader-tempid
                             :txes [{:db/id     team-tempid
                                     :eacl/id   (str team-uuid)
                                     :team/name (str "Team " t " of " account-uuid)}
                                    {:db/id   leader-tempid
                                     :eacl/id (str leader-uuid)}
                                    (impl/Relationship (->account account-tempid) :account (->team team-tempid))
                                    (impl/Relationship (->user leader-tempid) :leader (->team team-tempid))]}))

              ;; Create VPCs for this account
              vpc-data (for [v (range vpcs-per-acct)]
                         (let [vpc-tempid (d/tempid :db.part/user)
                               sa-tempid  (d/tempid :db.part/user)
                               vpc-uuid   (d/squuid)
                               sa-uuid    (d/squuid)]
                           {:vpc-tempid vpc-tempid
                            :sa-tempid  sa-tempid
                            :txes [{:db/id    vpc-tempid
                                    :eacl/id  (str vpc-uuid)
                                    :vpc/name (str "VPC " v " of " account-uuid)}
                                   {:db/id   sa-tempid
                                    :eacl/id (str sa-uuid)}
                                   (impl/Relationship (->account account-tempid) :account (->vpc vpc-tempid))
                                   (impl/Relationship (->user sa-tempid) :shared_admin (->vpc vpc-tempid))]}))

              ;; Round-robin team + vpc for server linkage
              team-tempids (mapv :team-tempid team-data)
              vpc-tempids  (mapv :vpc-tempid vpc-data)

              ;; Create servers linked to account + team + vpc
              server-txes (for [s (range servers-per-acct)]
                            (let [server-uuid   (d/squuid)
                                  server-tempid (d/tempid :db.part/user)
                                  team-tid      (nth team-tempids (mod s teams-per-acct))
                                  vpc-tid       (nth vpc-tempids (mod s vpcs-per-acct))]
                              [{:db/id          server-tempid
                                :server/account account-tempid
                                :server/name    (str "Server " server-uuid)
                                :eacl/id        (str server-uuid)}
                               (impl/Relationship (->account account-tempid) :account (->server server-tempid))
                               (impl/Relationship (->team team-tid) :team (->server server-tempid))
                               (impl/Relationship (->vpc vpc-tid) :vpc (->server server-tempid))]))

              ;; Account + owner txes
              account-txes [{:db/id   account-tempid
                             :eacl/id (str account-uuid)}
                            {:db/id        owner-tempid
                             :eacl/id      (str owner-uuid)
                             :user/account account-tempid}
                            (impl/Relationship (->platform :test/platform) :platform (->account account-tempid))
                            (impl/Relationship (->user owner-tempid) :owner (->account account-tempid))]

              all-txes (concat account-txes
                         (mapcat :txes team-data)
                         (mapcat :txes vpc-data)
                         (apply concat server-txes))]
          @(d/transact conn all-txes))))

    ;; Add 100 servers with direct shared_admin to super-user
    (let [sa-txes (for [_ (range 100)]
                    (let [server-uuid   (d/squuid)
                          server-tempid (d/tempid :db.part/user)]
                      [{:db/id       server-tempid
                        :server/name (str "Direct SA Server " server-uuid)
                        :eacl/id     (str server-uuid)}
                       (impl/Relationship (->user :user/super-user) :shared_admin (->server server-tempid))]))]
      @(d/transact conn (apply concat sa-txes)))

    ;; Give user-1 ownership of the first 2 accounts (deterministic test fixtures)
    ;; Query actual accounts via platform→account relationships, not just any eacl/id
    (let [account-ids (->> (eacl/read-relationships acl {:subject/type  :platform
                                                          :resource/type :account})
                           (map (comp :id :resource))
                           sort
                           (take 2))]
      (doseq [aid account-ids]
        @(d/transact conn [(impl/Relationship (->user :test/user1) :owner (->account [:eacl/id aid]))])))

    (prn 'seeding-complete)))
