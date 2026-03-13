(ns electric-starter-app.explorer-test
  (:require [clojure.test :refer [deftest is testing use-fixtures]]
            [datomic.api :as d]
            [eacl.core :as eacl]
            [electric-starter-app.eacl :as authz]
            [electric-starter-app.explorer :as explorer]
            [electric-starter-app.support :as support]))

(use-fixtures :each
  (fn [test-fn]
    (explorer/reset-caches!)
    (test-fn)
    (explorer/reset-caches!)))

(deftest known-user-directory-pages-from-live-eacl-data
  (support/with-test-conn* :smoke
    (fn [conn acl]
      (let [db1 (d/db conn)
            page-1 (explorer/paged-known-users db1 acl {:userPage 0})
            page-2 (explorer/paged-known-users db1 acl {:userPage 1})]
        (is (= 20 (count (:items page-1))))
        (is (= 20 (count (:items page-2))))
        (is (number? (:total page-1)))
        (is (pos? (:total page-1)))
        (is (= 1 (:page-start page-1)))
        (is (= 21 (:page-start page-2)))
        (is (:has-next? page-1))
        (is (string? (explorer/human-duration (:time page-1))))
        (is (not= (:items page-1) (:items page-2)))))))

(deftest known-user-directory-reflects-new-eacl-relationships-without-cache-reset
  (support/with-test-conn* :smoke
    (fn [conn acl]
      (let [db1         (d/db conn)
            before-page (explorer/paged-known-users db1 acl {:userPage 0})
            all-pages   (fn [db]
                          (loop [page 0
                                 users []]
                            (let [result (explorer/paged-known-users db acl {:userPage page})
                                  users' (into users (:items result))]
                              (if (:has-next? result)
                                (recur (inc page) users')
                                users'))))]
        @(d/transact conn [{:db/id "cache-user" :eacl/id "cache-user"}])
        (eacl/create-relationship! acl
          (authz/->user "cache-user")
          :owner
          (authz/->account "account-0001"))

        (let [db2        (d/db conn)
              after-page (explorer/paged-known-users db2 acl {:userPage 0})
              user-ids   (all-pages db2)]
          (is (= (inc (:total before-page)) (:total after-page)))
          (is (some #{"cache-user"} user-ids)))))))

(deftest resource-panel-pagination-uses-opaque-cursors
  (support/with-test-conn* :smoke
    (fn [conn acl]
      (let [db            (d/db conn)
            first-page    (explorer/resource-panel-data db acl
                            {:subjectId      "user-1"
                             :permission     "view"
                             :serverExpanded true})
            server-group-1 (some #(when (= :server (:resource-type %)) %) first-page)
            next-cursor    (:next-cursor server-group-1)
            page-1-ids     (mapv :id (:items server-group-1))
            second-page    (explorer/resource-panel-data db acl
                             {:subjectId      "user-1"
                              :permission     "view"
                              :serverExpanded true
                              :serverPrev     [next-cursor]})
            server-group-2 (some #(when (= :server (:resource-type %)) %) second-page)
            page-2-ids     (mapv :id (:items server-group-2))]
        (is (string? next-cursor))
        (is (= 20 (count page-1-ids)))
        (is (= 20 (count page-2-ids)))
        (is (empty? (clojure.set/intersection (set page-1-ids) (set page-2-ids))))))))

(deftest account-view-includes-admin
  (support/with-test-conn* :smoke
    (fn [conn acl]
      (let [db       (d/db conn)
            page     (eacl/lookup-resources acl
                       {:subject       (authz/->user "super-user")
                        :permission    :view
                        :resource/type :account
                        :limit         20})]
        (is (= [:view :admin] (explorer/permissions-for-resource db :account)))
        (is (= 8 (count (:data page))))))))

(deftest nested-resource-groups-page-by-section
  (support/with-test-conn* :smoke
    (fn [conn acl]
      (let [db            (d/db conn)
            account       {:type :account :id "account-0001"}
            section-key   (explorer/child-group-key account :server)
            first-page    (explorer/resource-panel-data db acl
                            {:subjectId           "user-1"
                             :permission          "view"
                             :accountExpanded     true
                             :expandedKeys        [(explorer/resource-key account)]
                             :expandedSectionKeys [section-key]})
            account-group (some #(when (= :account (:resource-type %)) %) first-page)
            account-node  (first (:items account-group))
            server-group-1 (some #(when (= :server (:resource-type %)) %) (get-in account-node [:children :groups]))
            next-cursor   (:next-cursor server-group-1)
            page-1-ids    (mapv :id (:items server-group-1))
            second-page   (explorer/resource-panel-data db acl
                            {:subjectId           "user-1"
                             :permission          "view"
                             :accountExpanded     true
                             :expandedKeys        [(explorer/resource-key account)]
                             :expandedSectionKeys [section-key]
                             :nestedPrev          {(keyword section-key) [next-cursor]}})
            account-node-2 (->> second-page
                                (some #(when (= :account (:resource-type %)) %))
                                :items
                                first)
            server-group-2 (some #(when (= :server (:resource-type %)) %) (get-in account-node-2 [:children :groups]))
            page-2-ids     (mapv :id (:items server-group-2))]
        (is (= 60 (:total server-group-1)))
        (is (= 20 (count page-1-ids)))
        (is (string? next-cursor))
        (is (= 20 (count page-2-ids)))
        (is (empty? (clojure.set/intersection (set page-1-ids) (set page-2-ids))))))))

(deftest nested-resource-groups-query-via-eacl-api
  (support/with-test-conn* :smoke
    (fn [conn acl]
      (let [db              (d/db conn)
            account         {:type :account :id "account-0001"}
            section-key     (explorer/child-group-key account :server)
            expected-total  (->> (eacl/read-relationships acl
                                 {:subject/type      :account
                                  :subject/id        "account-0001"
                                  :resource/type     :server
                                  :resource/relation :account})
                                (map :resource)
                                distinct
                                (filter #(eacl/can? acl (authz/->user "user-1") :view %))
                                count)
            panel           (explorer/resource-panel-data db acl
                              {:subjectId           "user-1"
                               :permission          "view"
                               :accountExpanded     true
                               :expandedKeys        [(explorer/resource-key account)]
                               :expandedSectionKeys [section-key]})
            account-group   (some #(when (= :account (:resource-type %)) %) panel)
            account-node    (first (:items account-group))
            server-group    (some #(when (= :server (:resource-type %)) %) (get-in account-node [:children :groups]))]
        (is (= expected-total (:total server-group)))
        (is (= 60 expected-total))))))

(deftest detail-data-preserves-selected-resource
  (support/with-test-conn* :smoke
    (fn [conn acl]
      (let [db      (d/db conn)
            details (explorer/resource-detail-data db acl
                      {:selectedResourceType "server"
                       :selectedResourceId   "server-0001-0001"
                       :subjectId            "user-1"})]
        (is (= "server-0001-0001" (get-in details [:resource :id])))
        (is (= :server (get-in details [:resource :type])))
        (is (seq (:permissions details)))))))

(deftest schema-panel-data-includes-source-and-permission-nodes
  (support/with-test-conn* :smoke
    (fn [conn _acl]
      (let [db         (d/db conn)
            panel-data (explorer/schema-panel-data db)]
        (is (string? (:schema-text panel-data)))
        (is (re-find #"definition account" (:schema-text panel-data)))
        (is (some #(= "permission" (:kind %)) (:nodes panel-data)))
        (is (some #(= "defines" (:kind %)) (:links panel-data)))
        (is (some #(= "permission" (:kind %)) (:links panel-data)))))))
