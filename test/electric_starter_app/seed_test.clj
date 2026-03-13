(ns electric-starter-app.seed-test
  (:require [clojure.test :refer [deftest is testing]]
            [datomic.api :as d]
            [eacl.core :as eacl]
            [electric-starter-app.data.seed :as seed]
            [electric-starter-app.eacl :as authz]
            [electric-starter-app.support :as support]))

(deftest install-schema-and-fixtures-uses-smoke-profile
  (support/with-test-conn* :smoke
    (fn [conn acl]
      (let [db          (d/db conn)
            seed-state  (seed/seed-state db)
            account-page (eacl/lookup-resources acl
                           {:subject       (authz/->user "user-1")
                            :permission    :admin
                            :resource/type :account
                            :limit         20})
            account-view-page (eacl/lookup-resources acl
                                {:subject       (authz/->user "super-user")
                                 :permission    :view
                                 :resource/type :account
                                 :limit         20})
            server-page  (eacl/lookup-resources acl
                           {:subject       (authz/->user "user-1")
                            :permission    :view
                            :resource/type :server
                            :limit         20})]
        (is (= :smoke (:seed/profile seed-state)))
        (is (= seed/seed-version (:seed/version seed-state)))
        (is (= 8 (d/q '[:find (count ?account) .
                        :where
                        [?account :account/name]]
                 db)))
        (is (= 2 (count (:data account-page))))
        (is (= 8 (count (:data account-view-page))))
        (is (= 20 (count (:data server-page))))
        (is (some? (:cursor server-page)))))))

(deftest install-schema-and-fixtures-skips-when-seed-marker-matches
  (let [uri (str "datomic:mem://eacl-datastar-seed-marker-" (random-uuid))]
    (d/create-database uri)
    (let [conn (d/connect uri)]
      (try
        (let [first-pass  (seed/install-schema+fixtures! conn {:seed/profile :smoke})
              first-count (d/q '[:find (count ?server) .
                                 :where
                                 [?server :server/name]]
                            (d/db conn))
              second-pass (seed/install-schema+fixtures! conn {:seed/profile :smoke})
              second-count (d/q '[:find (count ?server) .
                                  :where
                                  [?server :server/name]]
                             (d/db conn))]
          (is (= :seeded (:status first-pass)))
          (is (= :skipped (:status second-pass)))
          (is (= first-count second-count)))
        (finally
          (.release conn)
          (d/delete-database uri))))))

(deftest benchmark-profile-targets-seven-hundred-thousand-servers
  (require 'electric-starter-app.data.seed :reload)
  (let [{:keys [num-accounts servers-per-acct servers-per-tx direct-shared-servers]} (seed/profile-config :benchmark)]
    (is (= 700000 (+ (* num-accounts servers-per-acct)
                     direct-shared-servers)))
    (is (< servers-per-tx servers-per-acct))))
