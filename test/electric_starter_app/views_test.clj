(ns electric-starter-app.views-test
  (:require [clojure.string :as str]
            [clojure.test :refer [deftest is testing]]
            [electric-starter-app.views :as views]))

(defn- unescape-html
  [s]
  (-> s
      (str/replace "&amp;" "&")
      (str/replace "&apos;" "'")
      (str/replace "&lt;" "<")
      (str/replace "&gt;" ">")
      (str/replace "&quot;" "\"")))

(deftest subject-selection-resets-pagination-and-count-state
  (let [html (unescape-html (views/subject-panel
                              {:current-subject "user-1"
                               :permission      :view
                               :permissions     [:view :admin]
                               :quick-subjects  [{:id "user-1" :label "User 1"}]
                               :user-page       {:items ["user-1"]
                                                 :total 1
                                                 :time 1000000
                                                 :page-start 1
                                                 :page-end 1
                                                 :has-prev? false
                                                 :has-next? false}}))]
    (is (str/includes? html "$nestedPrev={}"))
    (is (str/includes? html "$accountPrev=[]"))
    (is (str/includes? html "$serverPrev=[]"))
    (is (str/includes? html "$countServer=null"))
    (is (str/includes? html "$countServerStatus=\"pending\""))
    (is (str/includes? html "sessionStorage.setItem('eacl-explorer-subject-id'"))
    (is (str/includes? html "@get('/sse/select-context')"))
    (is (not (str/includes? html "/sse/view-stream")))
    (is (not (str/includes? html "$expandedKeys=[]")))
    (is (not (str/includes? html "$accountExpanded=false")))))

(deftest permission-selection-resets-navigation
  (let [js (views/select-permission-js :admin)]
    (is (str/includes? js "$permission=\"admin\""))
    (is (str/includes? js "sessionStorage.setItem('eacl-explorer-permission'"))
    (is (str/includes? js "$nestedPrev={}"))
    (is (str/includes? js "@get('/sse/select-context')"))))

(deftest resource-pagination-keeps-count-route-out-of-next-button
  (let [html (unescape-html
               (views/resource-panel
                 {:groups [{:resource-type :server
                            :expanded?     true
                            :count-status  "done"
                            :page-start    1
                            :page-end      20
                            :page-number   1
                            :items         [{:type :server :id "server-0001-0001" :display-name "Server 1" :expandable? false}]
                            :next-cursor   "opaque-cursor"
                            :time          1000000}]
                  :selected-resource nil
                  :subject-id        "user-1"
                  :permission        :view}))]
    (is (str/includes? html "@get('/sse/resource-group?type=server')"))
    (is (not (str/includes? html "$selectedResourceId=null")))
    (is (not (str/includes? html "@get('/sse/resource-count?type=server'); @get('/sse/resource-panel')")))))

(deftest collapsed-resource-groups-render-count-placeholders
  (let [html (unescape-html
               (views/resource-panel
                 {:groups [{:resource-type :server
                            :expanded?     false
                            :count-status  "pending"
                            :page-number   1}]
                  :selected-resource nil
                  :subject-id        "user-1"
                  :permission        :view}))]
    (is (not (str/includes? html "data-init")))
    (is (str/includes? html "data-text=\"(() => {const total=$countServer;const time=$countServerTime;const status=$countServerStatus;"))))

(deftest expanding-a-group-does-not-restart-count-state
  (let [js (views/toggle-group-js :server)]
    (is (str/includes? js "$serverExpanded=nextExpanded"))
    (is (not (str/includes? js "countServerVersion")))
    (is (str/includes? js "@get('/sse/resource-group?type=server')"))))

(deftest detail-panel-subject-click-does-not-clear-selected-resource
  (let [html (unescape-html
               (views/detail-panel
                 {:resource        {:type :server :id "server-0001-0001" :display-name "Server 1"}
                  :current-subject "user-1"
                  :permissions     [{:permission :view
                                     :subjects   [{:type :user :id "user-1"}
                                                  {:type :user :id "user-2"}]}]}))]
    (is (str/includes? html "$subjectId=\"user-2\""))
    (is (not (str/includes? html "$selectedResourceId=null")))
    (is (not (str/includes? html "$selectedResourceType=null")))))

(deftest nested-resource-section-pagination-uses-dedicated-state
  (let [html (unescape-html
               (views/resource-panel
                 {:groups [{:resource-type :account
                            :expanded?     true
                            :count-status  "done"
                            :page-start    1
                            :page-end      1
                            :page-number   1
                            :items         [{:type        :account
                                             :id          "account-0001"
                                             :display-name "Account 1"
                                             :expandable? true
                                             :expanded?   true
                                             :children    {:groups [{:resource-type :server
                                                                     :section-key   "account|account-0001>server"
                            :expanded?     true
                            :page-start    1
                            :page-end      20
                            :page-number   1
                            :parent        {:type :account :id "account-0001"}
                            :parent-depth  1
                            :total         500
                            :next-cursor   "server-0001-0020"
                            :time          1000000
                            :items         [{:type :server :id "server-0001-0001" :display-name "Server 1" :expandable? false}]}]}}]}]
                  :selected-resource nil
                  :subject-id        "user-1"
                  :permission        :view}))]
    (is (str/includes? html "$expandedSectionKeys"))
    (is (str/includes? html "$nestedPrev={...($nestedPrev||{}), [\"account|account-0001>server\"]:"))
    (is (str/includes? html "@get('/sse/resource-section?parentType=account&parentId=account-0001&resourceType=server&depth=1')"))
    (is (str/includes? html "1–20 of 500 (1.00ms)"))))

(deftest schema-graph-panel-renders-canvas
  (let [html (views/schema-graph-panel {:schema-text "definition account {}"})]
    (is (str/includes? html "schema-graph-canvas"))
    (is (str/includes? html "Spice Schema"))
    (is (str/includes? html "definition account {}"))))

(deftest view-stream-host-renders-reconnectable-init
  (let [html (unescape-html (views/render-html (views/view-stream-host)))]
    (is (str/includes? html "id=\"view-stream-host\""))
    (is (str/includes? html "@get('/sse/view-stream')"))))
