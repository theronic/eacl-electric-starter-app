(ns electric-starter-app.data.seed
  (:require [datomic.api :as d]
            [eacl.datomic.impl :as impl :refer [Relationship Relation Permission]]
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

;; --- EACL Schema: Manual Relation/Permission approach ---

(def eacl-schema-fixtures
  [(Relation :platform :super_admin :user)
   (Relation :account :owner :user)                         ; Account has an owner (a user)
   (Relation :account :platform :platform)

   (Permission :account :admin {:relation :owner})          ; Owner of account gets admin on account
   (Permission :account :admin {:arrow :platform :relation :super_admin})

   ; definition account { permission view = owner + platform->super_admin }
   (Permission :account :view {:relation :owner})
   (Permission :account :view {:arrow :platform :relation :super_admin})

   (Relation :vpc :account :account)                        ; vpc, relation account: account.

   ; vpc { permission admin = account->admin + shared_admin }
   (Relation :vpc :shared_admin :user)
   (Relation :vpc :owner :user)

   ; vpc { permission admin = owner + account->admin + shared_admin
   (Permission :vpc :admin {:relation :owner})
   (Permission :vpc :admin {:arrow :account :permission :admin})
   (Permission :vpc :admin {:relation :shared_admin})

   (Relation :team :account :account)

   (Relation :server :account :account)
   (Relation :server :shared_admin :user)

   ; server { permission view = account + account->admin + shared_admin }
   (Permission :server :view {:relation :account})
   (Permission :server :view {:arrow :account :permission :admin})
   (Permission :server :view {:relation :shared_admin})

   (Permission :server :edit {:relation :account})

   ; server { permission admin = account->admin + shared_admin }
   (Permission :server :admin {:arrow :account :permission :admin})
   (Permission :server :admin {:relation :shared_admin})

   ; server { permission delete = account->admin + shared_admin }
   (Permission :server :delete {:arrow :account :permission :admin})
   (Permission :server :delete {:relation :shared_admin})

   ; server { permission reboot = account->admin }
   (Permission :server :reboot {:arrow :account :permission :admin})])

;; --- EACL Schema: SpiceDB DSL approach (for testing write-schema!) ---

(def eacl-schema-dsl
  "definition user {}

   definition platform {
     relation super_admin: user
   }

   definition account {
     relation owner: user
     relation platform: platform

     permission admin = owner + platform->super_admin
     permission view = owner + platform->super_admin
   }

   definition vpc {
     relation account: account
     relation shared_admin: user
     relation owner: user

     permission admin = owner + account->admin + shared_admin
   }

   definition team {
     relation account: account
   }

   definition server {
     relation account: account
     relation shared_admin: user

     permission view = account + account->admin + shared_admin
     permission edit = account
     permission admin = account->admin + shared_admin
     permission delete = account->admin + shared_admin
     permission reboot = account->admin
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
    :db/index       true}])

(def entity-fixtures
  [; Global Platform for Super Admins:
   {:db/id    "platform"
    :db/ident :test/platform
    :eacl/id  "platform"}

   ; Users:
   {:db/id    "user-1"
    :db/ident :test/user1
    :eacl/id  "user-1"}

   ; Super User can do all the things:
   {:db/id    "super-user"
    :db/ident :user/super-user
    :eacl/id  "super-user"}

   {:db/id    "user-2"
    :db/ident :test/user2
    :eacl/id  "user-2"}

   ; Accounts
   {:db/id    "account-1"
    :db/ident :test/account1
    :eacl/id  "account-1"}

   {:db/id    "account-2"
    :db/ident :test/account2
    :eacl/id  "account-2"}

   ; VPC
   {:db/id    "vpc-1"
    :db/ident :test/vpc
    :eacl/id  "vpc-1"}

   {:db/id    "vpc-2"
    :db/ident :test/vpc2
    :eacl/id  "vpc-2"}

   ; Team
   {:db/id    "team-1"
    :db/ident :test/team
    :eacl/id  "team-1"}

   {:db/id    "team-2"
    :db/ident :test/team2
    :eacl/id  "team-2"}

   ;; Servers:
   {:db/id       "server-1"
    :db/ident    :test/server1
    :server/name "Server 1 Test Fixture"
    :eacl/id     "server-1"}

   {:db/id       "server-2"
    :db/ident    :test/server2
    :server/name "Server 2 Test Fixture"
    :eacl/id     "server-2"}])

(defn make-relationship-fixtures []
  [(Relationship (->user "user-1") :owner (->account "account-1"))
   (Relationship (->user "super-user") :super_admin (->platform "platform"))
   (Relationship (->user "user-2") :owner (->account "account-2"))
   (Relationship (->platform "platform") :platform (->account "account-1"))
   (Relationship (->platform "platform") :platform (->account "account-2"))
   (Relationship (->account "account-1") :account (->vpc "vpc-1"))
   (Relationship (->account "account-2") :account (->vpc "vpc-2"))
   (Relationship (->account "account-1") :account (->team "team-1"))
   (Relationship (->account "account-2") :account (->team "team-2"))
   (Relationship (->account "account-1") :account (->server "server-1"))
   (Relationship (->account "account-2") :account (->server "server-2"))])

(defn tx! [conn tx-data]
  @(d/transact conn tx-data))

(defn ids->tempid-map [uuid-coll]
  (->> uuid-coll
    (reduce (fn [acc uuid]
              (assoc acc uuid (d/tempid :db.part/user)))
      {})))

(defn make-account-user-txes [account-tempid n]
  (let [user-uuids        (repeatedly n d/squuid)
        user-uuid->tempid (ids->tempid-map user-uuids)]
    (->> (for [user-uuid user-uuids]
           (let [user-tempid (user-uuid->tempid user-uuid)]
             [{:db/id        user-tempid
               :eacl/id      (str user-uuid)
               :user/account account-tempid}
              (impl/Relationship (->user user-tempid) :owner (->account account-tempid))]))
      (apply concat))))

(defn make-account-server-txes [account-tempid n]
  (let [server-uuids        (repeatedly n d/squuid)
        server-uuid->tempid (ids->tempid-map server-uuids)]
    (->> (for [server-uuid server-uuids]
           (let [server-tempid (server-uuid->tempid server-uuid)]
             [{:db/id          server-tempid
               :server/account account-tempid
               :server/name    (str "Servers " server-uuid)
               :eacl/id        (str server-uuid)}
              (impl/Relationship (->account account-tempid) :account (->server server-tempid))]))
      (apply concat))))

(defn make-account-txes [{:keys [num-users-per-account num-servers-per-account]} account-uuid]
  (let [account-tempid (d/tempid :db.part/user)
        account-txes   [{:db/id   account-tempid
                         :eacl/id (str account-uuid)}
                        (impl/Relationship (->platform :test/platform) :platform (->account account-tempid))]
        user-txes      (make-account-user-txes account-tempid num-users-per-account)
        server-txes    (make-account-server-txes account-tempid num-servers-per-account)]
    (concat account-txes user-txes server-txes)))

(defn server->user-ids
  "To validate EACL: directly queries user -> account <- server."
  [db server-id]
  (d/q '[:find [?user-id ...]
         :in $ ?server-id
         :where
         [?server :eacl/id ?server-id]
         [?server :server/account ?account]
         [?user :user/account ?account]
         [?user :eacl/id ?user-id]]
    db server-id))

(defn tx-commit-seeds-doseq!
  "Generate test data with specified number of users, accounts, and servers.
  Returns futures."
  [conn {:keys [num-accounts
                min-users-per-account
                max-users-per-account
                min-servers-per-account
                max-servers-per-account]}]
  (let [account-uuids (repeatedly num-accounts d/squuid)]
    (doall (for [[n account-uuid] (map-indexed vector account-uuids)]
             (do
               (when (zero? (mod n 50))
                 (prn 'transacting n 'of num-accounts))
               (let [txes (make-account-txes {:num-users-per-account   (+ min-users-per-account (rand-int (- max-users-per-account min-users-per-account)))
                                              :num-servers-per-account (+ min-servers-per-account (rand-int (- max-servers-per-account min-servers-per-account)))}
                            account-uuid)]
                 (d/transact conn txes)))))))

(defn install-schema+fixtures!
  "Installs EACL schema via manual Relation/Permission fixtures, seeds entities and bulk data."
  [conn]
  @(d/transact conn basic-schema)
  @(d/transact conn schema/v6-schema)
  @(d/transact conn eacl-schema-fixtures)
  @(d/transact conn (into entity-fixtures (make-relationship-fixtures)))

  (doall
    (mapv deref (tx-commit-seeds-doseq! conn {:num-accounts            500
                                              :min-users-per-account   10
                                              :max-users-per-account   15
                                              :min-servers-per-account 500
                                              :max-servers-per-account 1000}))
    nil)
  nil)

;; --- Multi-path benchmark schema ---
;; server.view has 4 paths: account->admin, team->admin, vpc->admin, shared_admin
;; This exercises cursor-tree with multiple divergent arrow paths through different intermediates.

(def multipath-schema-dsl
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

(def multipath-basic-schema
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

(defn make-multipath-server-txes
  "Creates servers that belong to an account AND are connected to a team and vpc."
  [account-tempid team-tempid vpc-tempid n]
  (for [_ (range n)]
    (let [server-uuid    (d/squuid)
          server-tempid  (d/tempid :db.part/user)]
      [{:db/id          server-tempid
        :server/account account-tempid
        :server/name    (str "Server " server-uuid)
        :eacl/id        (str server-uuid)}
       (impl/Relationship (->account account-tempid) :account (->server server-tempid))
       (impl/Relationship (->team team-tempid) :team (->server server-tempid))
       (impl/Relationship (->vpc vpc-tempid) :vpc (->server server-tempid))])))

(defn install-multipath-schema+fixtures!
  "Installs multi-path schema (4 divergent paths for server.view) and seeds:
  - 1 platform, 1 super-user
  - 500 accounts, each with 1 owner
  - 2000 teams (4 per account), each with 1 leader
  - 1000 VPCs (2 per account), each with 1 shared_admin
  - ~375k servers (750 per account), each linked to account + team + vpc
  - 100 servers with direct shared_admin (user-level direct relation)"
  [conn]
  (let [acl (eacl.datomic.core/make-client conn {:entity->object-id (fn [ent] (:eacl/id ent))
                                                  :object-id->ident  (fn [obj-id] [:eacl/id obj-id])})]
    ;; Schema
    @(d/transact conn multipath-basic-schema)
    @(d/transact conn schema/v6-schema)
    (eacl/write-schema! acl multipath-schema-dsl)

    ;; Platform + super-user
    @(d/transact conn [{:db/id    "platform"
                        :db/ident :test/platform
                        :eacl/id  "platform"}
                       {:db/id    "super-user"
                        :db/ident :user/super-user
                        :eacl/id  "super-user"}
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
                          (let [team-tempid  (d/tempid :db.part/user)
                                leader-tempid (d/tempid :db.part/user)
                                team-uuid    (d/squuid)
                                leader-uuid  (d/squuid)]
                            {:team-tempid  team-tempid
                             :leader-tempid leader-tempid
                             :txes [{:db/id    team-tempid
                                     :eacl/id  (str team-uuid)
                                     :team/name (str "Team " t " of " account-uuid)}
                                    {:db/id   leader-tempid
                                     :eacl/id (str leader-uuid)}
                                    (impl/Relationship (->account account-tempid) :account (->team team-tempid))
                                    (impl/Relationship (->user leader-tempid) :leader (->team team-tempid))]}))

              ;; Create VPCs for this account
              vpc-data (for [v (range vpcs-per-acct)]
                         (let [vpc-tempid   (d/tempid :db.part/user)
                               sa-tempid    (d/tempid :db.part/user)
                               vpc-uuid     (d/squuid)
                               sa-uuid      (d/squuid)]
                           {:vpc-tempid vpc-tempid
                            :sa-tempid  sa-tempid
                            :txes [{:db/id   vpc-tempid
                                    :eacl/id (str vpc-uuid)
                                    :vpc/name (str "VPC " v " of " account-uuid)}
                                   {:db/id   sa-tempid
                                    :eacl/id (str sa-uuid)}
                                   (impl/Relationship (->account account-tempid) :account (->vpc vpc-tempid))
                                   (impl/Relationship (->user sa-tempid) :shared_admin (->vpc vpc-tempid))]}))

              ;; Pick one team + vpc for server linkage (round-robin)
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

    (prn 'multipath-seeding-complete)))

(defn install-schema+fixtures-dsl!
  "Installs EACL schema via SpiceDB DSL string, seeds entities and bulk data.
  Requires acl client (which requires conn + v6-schema to be transacted first)."
  [conn acl]
  @(d/transact conn basic-schema)
  @(d/transact conn schema/v6-schema)
  (eacl/write-schema! acl eacl-schema-dsl)
  @(d/transact conn (into entity-fixtures (make-relationship-fixtures)))

  (doall
    (mapv deref (tx-commit-seeds-doseq! conn {:num-accounts            500
                                              :min-users-per-account   10
                                              :max-users-per-account   15
                                              :min-servers-per-account 500
                                              :max-servers-per-account 1000}))
    nil)
  nil)
