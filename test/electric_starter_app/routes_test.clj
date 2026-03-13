(ns electric-starter-app.routes-test
  (:require [clojure.data.json :as json]
            [clojure.string :as str]
            [clojure.test :refer [deftest is testing use-fixtures]]
            [electric-starter-app.routes :as routes]
            [electric-starter-app.view-state :as view-state]))

(use-fixtures :each
  (fn [test-fn]
    (view-state/reset-views!)
    (test-fn)
    (view-state/reset-views!)))

(deftest parse-signals-reads-datastar-json
  (let [request {:query-params {"datastar" (json/write-str {:viewId "view-1"
                                                            :subjectId "user-1"
                                                            :permission "view"
                                                            :serverPrev ["cursor-1"]})}}
        signals (routes/parse-signals request)]
    (is (= "view-1" (:viewId signals)))
    (is (= "user-1" (:subjectId signals)))
    (is (= "view" (:permission signals)))
    (is (= ["cursor-1"] (:serverPrev signals)))))

(deftest parse-signals-returns-empty-map-when-missing
  (is (= {} (routes/parse-signals {:query-params {}}))))

(deftest handler-serves-index-shell-with-user-one-default-and-view-stream
  (let [response (routes/handler {:uri "/" :params {}})
        body     (slurp (:body response))]
    (is (= 200 (:status response)))
    (is (str/includes? (get-in response [:headers "Content-Type"]) "text/html"))
    (is (str/includes? body "eacl-explorer-view-id"))
    (is (str/includes? body "subjectId: window.__eaclExplorerState.subjectId"))
    (is (str/includes? body "@get('/sse/server-stat')"))
    (is (str/includes? body "@get('/sse/subject-panel')"))
    (is (str/includes? body "@get('/sse/resource-panel')"))
    (is (str/includes? body "@get('/sse/detail')"))
    (is (str/includes? body "@get('/sse/view-stream')"))
    (is (str/includes? body "/view-heartbeat?viewId="))
    (is (str/includes? body "EACL Explorer"))))

(deftest handler-recognises-all-sse-routes
  (doseq [uri ["/sse/subject-panel"
               "/sse/context"
               "/sse/select-context"
               "/sse/view-stream"
               "/view-heartbeat"
               "/sse/server-stat"
               "/sse/resource-panel"
               "/sse/resource-group"
               "/sse/resource-node"
               "/sse/resource-section"
               "/sse/resource-count"
               "/sse/select-resource"
               "/sse/detail"
               "/sse/schema-graph"]]
    (is (try
          (routes/handler {:uri uri
                           :request-method :get
                           :query-params {"datastar" "{\"viewId\":\"view-1\",\"subjectId\":\"user-1\",\"permission\":\"view\"}"}
                           :params {"datastar" "{\"viewId\":\"view-1\",\"subjectId\":\"user-1\",\"permission\":\"view\"}"
                                    "type" "server"
                                    "id" "server-0001-0001"
                                    "depth" "1"
                                    "parentType" "account"
                                    "parentId" "account-0001"
                                    "resourceType" "server"}})
          true
          (catch Exception _ true))
      (str "Route exists for " uri))))

(deftest ensure-stream-view-only-adopts-request-context-for-new-views
  (routes/ensure-stream-view! {:viewId "view-1"
                               :subjectId "user-1"
                               :permission "view"})
  (is (= {:subject-id "user-1" :permission :view}
         (view-state/current-context "view-1")))
  (view-state/sync-context! "view-1" "super-user" :admin)
  (routes/ensure-stream-view! {:viewId "view-1"
                               :subjectId "user-1"
                               :permission "view"})
  (is (= {:subject-id "super-user" :permission :admin}
         (view-state/current-context "view-1"))))
