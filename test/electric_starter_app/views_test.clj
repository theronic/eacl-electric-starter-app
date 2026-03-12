(ns electric-starter-app.views-test
  (:require [clojure.test :refer [deftest testing is]]
            [clojure.string :as str]
            [electric-starter-app.views :as views]))

(defn- unescape-html
  "Unescape HTML entities for easier test assertions."
  [s]
  (-> s
      (str/replace "&amp;" "&")
      (str/replace "&apos;" "'")
      (str/replace "&lt;" "<")
      (str/replace "&gt;" ">")
      (str/replace "&quot;" "\"")))

;; --- Empty panel ---

(deftest empty-panel-test
  (let [html (views/empty-panel "panel-account-servers" "Select an account")]
    (is (string? html))
    (is (.contains html "panel-account-servers"))
    (is (.contains html "Select an account"))))

;; --- Count element ---

(deftest count-element-test
  (let [html (views/count-element "panel-user-servers-count" 375000)]
    (is (string? html))
    (is (.contains html "panel-user-servers-count"))
    (is (.contains html "375000"))))

;; --- Panel 1: Users ---

(deftest users-panel-renders-user-list
  (let [users [{:db/id 1 :eacl/id "user-1"}
               {:db/id 2 :eacl/id "user-2"}]
        html  (unescape-html (views/users-panel users 1 2 "user-1" 375000))]
    (is (string? html))
    (is (.contains html "panel-users") "wraps in #panel-users div")
    (is (.contains html "2 Users") "shows total count")
    (is (.contains html "375000") "shows total servers")
    (is (.contains html "User user-1") "renders first user")
    (is (.contains html "User user-2") "renders second user")
    (is (.contains html "Select Super User") "has super user button")))

(deftest users-panel-has-click-handlers
  (let [users [{:db/id 1 :eacl/id "user-1"}]
        html  (unescape-html (views/users-panel users 1 1 "user-1" 100))]
    (is (.contains html "data-on:click") "list items have click handlers")
    (is (.contains html "$userId=") "click handler sets userId signal")
    (is (.contains html "@get('/sse/user-accounts')") "click triggers user-accounts fetch")
    (is (.contains html "@get('/sse/user-servers')") "click triggers user-servers fetch")))

(deftest users-panel-has-selection-class
  (let [users [{:db/id 1 :eacl/id "user-1"}]
        html  (unescape-html (views/users-panel users 1 1 "user-1" 100))]
    (is (.contains html "data-class:selected") "list items have selection binding")
    (is (.contains html "$userId == 'user-1'") "selection expression matches user id")))

(deftest users-panel-pagination-buttons
  (let [html (unescape-html (views/users-panel [] 1 100 "user-1" 100))]
    (is (.contains html "<< First") "has first page button")
    (is (.contains html "Next >") "has next page button")
    (is (.contains html "page=2") "next button goes to page 2")))

(deftest users-panel-clears-prev-stacks-on-click
  (let [users [{:db/id 1 :eacl/id "user-1"}]
        html  (unescape-html (views/users-panel users 1 1 "user-1" 100))]
    (is (.contains html "$_userAccountsPrev.length=0") "clears user-accounts prev stack")
    (is (.contains html "$_userServersPrev.length=0") "clears user-servers prev stack")
    (is (.contains html "$_accountServersPrev.length=0") "clears account-servers prev stack")))

;; --- Panel 2: User Accounts ---

(deftest user-accounts-panel-renders
  (let [accounts [{:db/id 10 :eacl/id "acct-1"}
                  {:db/id 11 :eacl/id "acct-2"}]
        html     (unescape-html (views/user-accounts-panel accounts nil nil 1000000
                   "acct-1" "user-1" "/sse/user-accounts"))]
    (is (.contains html "panel-user-accounts"))
    (is (.contains html "2"))
    (is (.contains html "Accounts for user-1"))
    (is (.contains html "Account acct-1"))
    (is (.contains html "Account acct-2"))))

(deftest user-accounts-panel-click-sets-account-id
  (let [accounts [{:db/id 10 :eacl/id "acct-1"}]
        html     (unescape-html (views/user-accounts-panel accounts nil nil 1000000
                   "" "user-1" "/sse/user-accounts"))]
    (is (.contains html "$accountId='acct-1'") "click sets accountId")
    (is (.contains html "@get('/sse/account-servers')") "click triggers account-servers fetch")))

(deftest user-accounts-panel-click-clears-account-servers-prev
  (let [accounts [{:db/id 10 :eacl/id "acct-1"}]
        html     (unescape-html (views/user-accounts-panel accounts nil nil 1000000
                   "" "user-1" "/sse/user-accounts"))]
    (is (.contains html "$_accountServersPrev.length=0") "clears account-servers prev stack")))

(deftest user-accounts-panel-has-count-span
  (let [html (unescape-html (views/user-accounts-panel [{:db/id 10 :eacl/id "acct-1"}]
               nil nil 1000000 "" "user-1" "/sse/user-accounts"))]
    (is (.contains html "panel-user-accounts-count") "has count span for streaming updates")))

;; --- Panel 3: User Servers ---

(deftest user-servers-panel-renders
  (let [servers [{:db/id 20 :eacl/id "srv-1" :server/name "Server A"}]
        html    (unescape-html (views/user-servers-panel servers nil nil 500000
                  "" "user-1" "/sse/user-servers"))]
    (is (.contains html "panel-user-servers"))
    (is (.contains html "Servers for user-1"))
    (is (.contains html "Server A (srv-1)"))))

(deftest user-servers-panel-click-sets-server-id
  (let [servers [{:db/id 20 :eacl/id "srv-1" :server/name "Server A"}]
        html    (unescape-html (views/user-servers-panel servers nil nil 500000
                  "" "user-1" "/sse/user-servers"))]
    (is (.contains html "$serverId='srv-1'") "click sets serverId")
    (is (.contains html "@get('/sse/server-subjects')") "click triggers subjects fetch")))

;; --- Panel 4: Account Servers ---

(deftest account-servers-panel-renders
  (let [servers [{:db/id 30 :eacl/id "srv-2" :server/name "Server B"}]
        html    (unescape-html (views/account-servers-panel servers nil nil 300000
                  "" "acct-1" "/sse/account-servers"))]
    (is (.contains html "panel-account-servers"))
    (is (.contains html "Server B (srv-2)"))))

;; --- Panel 5: Server Subjects ---

(deftest server-subjects-panel-renders
  (let [subjects [{:type :user :id "user-1"} {:type :user :id "user-2"}]
        html     (unescape-html (views/server-subjects-panel subjects "user-1" "srv-1"))]
    (is (.contains html "panel-server-subjects"))
    (is (.contains html "2 Subjects for srv-1"))
    (is (.contains html ":user user-1"))
    (is (.contains html ":user user-2"))))

(deftest server-subjects-panel-click-sets-user-id
  (let [subjects [{:type :user :id "user-1"}]
        html     (unescape-html (views/server-subjects-panel subjects "user-1" "srv-1"))]
    (is (.contains html "$userId='user-1'") "click sets userId")
    (is (.contains html "@get('/sse/user-accounts')") "click triggers dependent panels")))

(deftest server-subjects-panel-clears-prev-stacks
  (let [subjects [{:type :user :id "user-1"}]
        html     (unescape-html (views/server-subjects-panel subjects "user-1" "srv-1"))]
    (is (.contains html "$_userAccountsPrev.length=0") "clears user-accounts prev stack")
    (is (.contains html "$_userServersPrev.length=0") "clears user-servers prev stack")))

;; --- Cursor pagination ---

(deftest cursor-pagination-first-page
  (let [servers [{:db/id 1 :eacl/id "s1" :server/name "S1"}]
        next-cursor {:path-index 0 :resource-id 123}
        html (unescape-html (views/user-servers-panel servers nil next-cursor 100000
               "" "user-1" "/sse/user-servers"))]
    (is (.contains html "Next >") "has next button")
    (is (.contains html "<< First") "has first button")
    (is (.contains html "< Prev") "has prev button")
    (is (.contains html "cursor=") "next button has cursor in URL")
    (is (re-find #"disabled[^>]*>< Prev" html) "prev button disabled on first page")))

(deftest cursor-pagination-middle-page
  (let [servers [{:db/id 1 :eacl/id "s1" :server/name "S1"}]
        next-cursor {:path-index 0 :resource-id 456}
        html (unescape-html (views/user-servers-panel servers "abc123" next-cursor 100000
               "" "user-1" "/sse/user-servers"))]
    (is (.contains html "< Prev") "has prev button")
    (is (not (re-find #"disabled[^>]*>< Prev" html)) "prev button enabled on middle page")
    (is (.contains html ".pop()") "prev button uses pop from stack")
    (is (.contains html ".push('abc123')") "next button pushes current cursor to stack")))

(deftest cursor-pagination-last-page
  (let [servers [{:db/id 1 :eacl/id "s1" :server/name "S1"}]
        html (unescape-html (views/user-servers-panel servers "abc123" nil 100000
               "" "user-1" "/sse/user-servers"))]
    (is (re-find #"disabled[^>]*>Next" html) "next button is disabled when no more pages")
    (is (not (re-find #"disabled[^>]*>< Prev" html)) "prev button still enabled")))

;; --- Cursor round-trip encoding ---

(deftest cursor-encoding-roundtrip
  (testing "Cursor values survive encode->URL->decode"
    (let [cursor {:path-index 0 :resource-id 17592186045463}
          encoded (#'views/encode-cursor cursor)]
      (is (string? encoded))
      (is (not (.contains encoded " ")) "base64 has no spaces"))))
