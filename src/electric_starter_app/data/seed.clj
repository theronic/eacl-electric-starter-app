(ns electric-starter-app.data.seed
  (:require [clojure.tools.logging :as log]
            [datomic.api :as d]
            [eacl.core :as eacl]
            [eacl.datomic.core :as eacl.datomic]
            [eacl.datomic.impl :as impl :refer [Relationship]]
            [eacl.datomic.schema :as schema]
            [electric-starter-app.eacl :refer [->account ->platform ->server ->team ->user ->vpc]]))

(def seed-version 3)
(def seed-marker-id "electric-starter-app/seed-state")
(def default-seed-profile
  (keyword (or (System/getenv "EACL_SEED_PROFILE") "benchmark")))

(def seed-profiles
  {:benchmark {:num-accounts          350
               :accounts-per-tx       5
               :teams-per-acct        4
               :vpcs-per-acct         2
               :servers-per-tx        250
               :servers-per-acct      2000
               :direct-shared-servers 0
               :primary-owned-accounts 2}
   :smoke     {:num-accounts          8
               :accounts-per-tx       8
               :teams-per-acct        3
               :vpcs-per-acct         2
               :servers-per-tx        25
               :servers-per-acct      60
               :direct-shared-servers 12
               :primary-owned-accounts 2}})

(def multipath-schema-dsl
  "definition user {}

   definition platform {
     relation super_admin: user
   }

   definition account {
     relation owner: user
     relation platform: platform

     permission admin = owner + platform->super_admin
     permission view = admin
   }

   definition team {
     relation account: account
     relation leader: user

     permission admin = account->admin + leader
     permission view = admin
   }

   definition vpc {
     relation account: account
     relation shared_admin: user

     permission admin = account->admin + shared_admin
     permission view = admin
   }

   definition server {
     relation account: account
     relation team: team
     relation vpc: vpc
     relation shared_admin: user

     permission admin = account->admin + shared_admin
     permission view = admin + account->view + team->view + vpc->view + shared_admin
   }")

(def basic-attrs
  [{:db/ident       :account/name
    :db/doc         "Human-readable account label for the explorer."
    :db/valueType   :db.type/string
    :db/cardinality :db.cardinality/one
    :db/index       true}

   {:db/ident       :team/name
    :db/doc         "Human-readable team label for the explorer."
    :db/valueType   :db.type/string
    :db/cardinality :db.cardinality/one
    :db/index       true}

   {:db/ident       :vpc/name
    :db/doc         "Human-readable vpc label for the explorer."
    :db/valueType   :db.type/string
    :db/cardinality :db.cardinality/one
    :db/index       true}

   {:db/ident       :server/name
    :db/doc         "Human-readable server label for the explorer."
    :db/valueType   :db.type/string
    :db/cardinality :db.cardinality/one
    :db/index       true}

   {:db/ident       :seed/profile
    :db/doc         "Installed seed profile."
    :db/valueType   :db.type/keyword
    :db/cardinality :db.cardinality/one
    :db/index       true}

   {:db/ident       :seed/version
    :db/doc         "Installed seed version."
    :db/valueType   :db.type/long
    :db/cardinality :db.cardinality/one}])

(defn- make-acl
  [conn]
  (eacl.datomic/make-client conn
    {:entity->object-id (fn [entity] (:eacl/id entity))
     :object-id->ident  (fn [object-id] [:eacl/id object-id])}))

(defn- tx-relationships
  [db relationships]
  (mapcat #(impl/tx-relationship db %) relationships))

(defn normalize-profile
  [profile]
  (let [profile' (keyword (name (or profile default-seed-profile)))]
    (or (get seed-profiles profile')
        (throw (ex-info (str "Unknown seed profile " profile')
                 {:profile profile'})))
    profile'))

(defn profile-config
  [profile]
  (get seed-profiles (normalize-profile profile)))

(defn seed-state
  [db]
  (when (d/entid db :eacl/id)
    (when (d/entid db [:eacl/id seed-marker-id])
      (d/pull db [:eacl/id :seed/profile :seed/version] [:eacl/id seed-marker-id]))))

(defn seeded?
  [db profile]
  (= {:seed/profile profile
      :seed/version seed-version}
     (select-keys (or (seed-state db) {})
       [:seed/profile :seed/version])))

(defn seed-state-summary
  [db]
  (select-keys (or (seed-state db) {})
    [:seed/profile :seed/version]))

(defn- existing-data?
  [db]
  (or (and (d/entid db :eacl/id)
           (d/entid db [:eacl/id "platform"]))
      (and (d/entid db :server/name)
           (d/q '[:find ?entity .
                  :where
                  [?entity :server/name]]
             db))))

(defn- pad
  [n]
  (format "%04d" n))

(defn- account-id [account-n] (str "account-" (pad account-n)))
(defn- account-name [account-n] (str "Account " (pad account-n)))
(defn- owner-id [account-n] (str "owner-" (pad account-n)))
(defn- team-id [account-n team-n] (format "team-%s-%02d" (pad account-n) team-n))
(defn- team-name [account-n team-n] (format "Team %02d / %s" team-n (account-name account-n)))
(defn- leader-id [account-n team-n] (format "leader-%s-%02d" (pad account-n) team-n))
(defn- vpc-id [account-n vpc-n] (format "vpc-%s-%02d" (pad account-n) vpc-n))
(defn- vpc-name [account-n vpc-n] (format "VPC %02d / %s" vpc-n (account-name account-n)))
(defn- vpc-admin-id [account-n vpc-n] (format "shared-admin-%s-%02d" (pad account-n) vpc-n))
(defn- server-id [account-n server-n] (format "server-%s-%04d" (pad account-n) server-n))
(defn- server-name [account-n server-n] (format "Server %04d / %s" server-n (account-name account-n)))
(defn- shared-server-id [server-n] (format "shared-server-%04d" server-n))
(defn- shared-server-name [server-n] (format "Shared Admin Server %04d" server-n))

(defn- install-foundation!
  [conn]
  @(d/transact conn basic-attrs)
  @(d/transact conn schema/v7-schema)
  (eacl/write-schema! (make-acl conn) multipath-schema-dsl))

(defn- install-root-entities!
  [conn]
  (let [db (d/db conn)]
    @(d/transact conn
       (concat
        [{:db/id    "platform"
          :eacl/id  "platform"}
         {:db/id    "super-user"
          :eacl/id  "super-user"}
         {:db/id    "user-1"
          :eacl/id  "user-1"}
         {:db/id    "user-2"
          :eacl/id  "user-2"}]
        (tx-relationships db
          [(Relationship (->user "super-user") :super_admin (->platform "platform"))])))))

(defn- transact!
  [conn tx-data]
  (when-let [tx-data' (seq tx-data)]
    @(d/transact conn (vec tx-data'))))

(defn- chunk-size
  [profile-config' config-key fallback]
  (max 1 (long (or (get profile-config' config-key) fallback 1))))

(defn- account-layout
  [account-n {:keys [teams-per-acct vpcs-per-acct]}]
  (let [account-id' (account-id account-n)
        teams       (mapv (fn [team-n]
                            {:id        (team-id account-n team-n)
                             :leader-id (leader-id account-n team-n)
                             :name      (team-name account-n team-n)})
                      (range 1 (inc teams-per-acct)))
        vpcs        (mapv (fn [vpc-n]
                            {:id              (vpc-id account-n vpc-n)
                             :shared-admin-id (vpc-admin-id account-n vpc-n)
                             :name            (vpc-name account-n vpc-n)})
                      (range 1 (inc vpcs-per-acct)))]
    {:account-n account-n
     :account   {:id   account-id'
                 :name (account-name account-n)}
     :owner-id  (owner-id account-n)
     :teams     teams
     :team-ids  (mapv :id teams)
     :vpcs      vpcs
     :vpc-ids   (mapv :id vpcs)}))

(defn- account-layouts
  [{:keys [num-accounts] :as profile-config'}]
  (mapv #(account-layout % profile-config')
    (range 1 (inc num-accounts))))

(defn- account-structure-tx
  [db {:keys [account owner-id teams vpcs]}]
  (let [account-id' (:id account)
        entities    (concat
                     [{:db/id        account-id'
                       :eacl/id      account-id'
                       :account/name (:name account)}
                      {:db/id   owner-id
                       :eacl/id owner-id}]
                     (mapcat (fn [{:keys [id leader-id name]}]
                               [{:db/id     id
                                 :eacl/id   id
                                 :team/name name}
                                {:db/id   leader-id
                                 :eacl/id leader-id}])
                       teams)
                     (mapcat (fn [{:keys [id shared-admin-id name]}]
                               [{:db/id    id
                                 :eacl/id  id
                                 :vpc/name name}
                                {:db/id   shared-admin-id
                                 :eacl/id shared-admin-id}])
                       vpcs))
        relationships
        (concat
         [(Relationship (->platform "platform") :platform (->account account-id'))
          (Relationship (->user owner-id) :owner (->account account-id'))]
         (mapcat (fn [{:keys [id leader-id]}]
                   [(Relationship (->account account-id') :account (->team id))
                    (Relationship (->user leader-id) :leader (->team id))])
           teams)
         (mapcat (fn [{:keys [id shared-admin-id]}]
                   [(Relationship (->account account-id') :account (->vpc id))
                    (Relationship (->user shared-admin-id) :shared_admin (->vpc id))])
           vpcs))]
    (concat entities
      (tx-relationships db relationships))))

(defn- account-server-chunk-tx
  [db {:keys [account-n account team-ids vpc-ids]} server-ns]
  (let [account-id'    (:id account)
        team-count     (count team-ids)
        vpc-count      (count vpc-ids)
        entities       (for [server-n server-ns]
                         (let [server-id' (server-id account-n server-n)]
                           {:db/id       server-id'
                            :eacl/id     server-id'
                            :server/name (server-name account-n server-n)}))
        relationships  (mapcat (fn [server-n]
                                 (let [server-id' (server-id account-n server-n)
                                       team-id'   (nth team-ids (mod (dec server-n) team-count))
                                       vpc-id'    (nth vpc-ids (mod (dec server-n) vpc-count))]
                                   [(Relationship (->account account-id') :account (->server server-id'))
                                    (Relationship (->team team-id') :team (->server server-id'))
                                    (Relationship (->vpc vpc-id') :vpc (->server server-id'))]))
                           server-ns)]
    (concat entities
      (tx-relationships db relationships))))

(defn- install-account-structures!
  [conn profile-config' layouts]
  (doseq [layout-group (partition-all (chunk-size profile-config' :accounts-per-tx 1) layouts)]
    (let [db         (d/db conn)
          first-acct (:account-n (first layout-group))
          last-acct  (:account-n (last layout-group))
          tx-data    (mapcat #(account-structure-tx db %) layout-group)]
      (log/info "Seeding account structures" first-acct "to" last-acct "of" (:num-accounts profile-config'))
      (transact! conn tx-data))))

(defn- install-account-servers!
  [conn profile-config' layouts]
  (let [servers-per-acct (:servers-per-acct profile-config')
        servers-per-tx   (chunk-size profile-config' :servers-per-tx servers-per-acct)]
    (doseq [{:keys [account-n] :as layout} layouts]
      (doseq [server-chunk (partition-all servers-per-tx (range 1 (inc servers-per-acct)))]
        (let [db           (d/db conn)
              first-server (first server-chunk)
              last-server  (last server-chunk)]
          (log/info "Seeding servers for account" account-n
            "range" first-server "-" last-server
            "of" servers-per-acct)
          (transact! conn
            (account-server-chunk-tx db layout server-chunk)))))))

(defn- install-accounts!
  [conn profile-config']
  (let [layouts (account-layouts profile-config')]
    (install-account-structures! conn profile-config' layouts)
    (install-account-servers! conn profile-config' layouts)))

(defn- direct-shared-server-chunk-tx
  [db server-ns]
  (concat
   (for [server-n server-ns]
     {:db/id       (shared-server-id server-n)
      :eacl/id     (shared-server-id server-n)
      :server/name (shared-server-name server-n)})
   (tx-relationships db
     (for [server-n server-ns]
       (Relationship (->user "super-user") :shared_admin (->server (shared-server-id server-n)))))))

(defn- install-direct-shared-servers!
  [conn {:keys [direct-shared-servers] :as profile-config'}]
  (doseq [server-chunk (partition-all (chunk-size profile-config' :servers-per-tx direct-shared-servers)
                        (range 1 (inc direct-shared-servers)))]
    (let [db           (d/db conn)
          first-server (first server-chunk)
          last-server  (last server-chunk)]
      (log/info "Seeding direct shared-admin servers" first-server "to" last-server "of" direct-shared-servers)
      (transact! conn
        (direct-shared-server-chunk-tx db server-chunk)))))

(defn- install-deterministic-fixtures!
  [conn {:keys [primary-owned-accounts]}]
  (let [db (d/db conn)]
    @(d/transact conn
       (tx-relationships db
         (concat
          (for [account-n (range 1 (inc primary-owned-accounts))]
            (Relationship (->user "user-1") :owner (->account (account-id account-n))))
          [(Relationship (->user "user-2") :owner (->account (account-id (max 1 primary-owned-accounts))))])))))

(defn- install-seed-marker!
  [conn profile]
  @(d/transact conn
     [{:db/id         "seed-state"
       :eacl/id       seed-marker-id
       :seed/profile  profile
       :seed/version  seed-version}]))

(defn install-schema+fixtures!
  ([conn]
   (install-schema+fixtures! conn {:seed/profile default-seed-profile}))
  ([conn {:keys [seed/profile]}]
   (let [profile'        (normalize-profile profile)
         profile-config' (profile-config profile')
         db              (d/db conn)]
     (cond
       (seeded? db profile')
       (do
         (log/info "Seed state already matches" profile' "v" seed-version ", skipping.")
         {:status :skipped
          :profile profile'
          :seed/version seed-version})

       (existing-data? db)
       (throw
        (ex-info
         (str "Database already contains data but does not match the expected seed marker for "
              profile' ". Restart with a fresh in-memory database.")
         {:expected-profile profile'
          :expected-version seed-version
          :existing-state   (seed-state-summary db)}))

       :else
       (do
         (log/info "Installing schema and fixtures for profile" profile')
         (install-foundation! conn)
         (install-root-entities! conn)
         (install-accounts! conn profile-config')
         (install-direct-shared-servers! conn profile-config')
         (install-deterministic-fixtures! conn profile-config')
         (install-seed-marker! conn profile')
         (log/info "Seed install complete for profile" profile')
         {:status :seeded
          :profile profile'
          :seed/version seed-version
          :totals {:accounts     (:num-accounts profile-config')
                   :teams        (* (:num-accounts profile-config') (:teams-per-acct profile-config'))
                   :vpcs         (* (:num-accounts profile-config') (:vpcs-per-acct profile-config'))
                   :servers      (+ (* (:num-accounts profile-config') (:servers-per-acct profile-config'))
                                    (:direct-shared-servers profile-config'))}})))))
