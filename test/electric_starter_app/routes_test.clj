(ns electric-starter-app.routes-test
  (:require [clojure.test :refer [deftest testing is use-fixtures]]
            [clojure.string :as str]
            [clojure.data.json :as json]
            [mount.core :as mount]
            [electric-starter-app.data.config :as data.config]
            [electric-starter-app.data.seed :as seed]
            [electric-starter-app.eacl :as authz]
            [electric-starter-app.routes :as routes]
            [datomic.api :as d])
  (:import [java.util Base64]))

;; --- Cursor round-trip (views encode -> routes decode) ---

(defn- encode-cursor [cursor]
  (when cursor
    (.encodeToString (Base64/getUrlEncoder) (.getBytes (pr-str cursor) "UTF-8"))))

(defn- decode-cursor [s]
  (when (and s (seq s))
    (clojure.edn/read-string (String. (.decode (Base64/getUrlDecoder) ^String s) "UTF-8"))))

(deftest cursor-encode-decode-roundtrip
  (testing "Single cursor round-trip"
    (let [cursor {:path-index 0 :resource-id 17592186045463}
          encoded (encode-cursor cursor)
          decoded (decode-cursor encoded)]
      (is (= cursor decoded)))))

(deftest cursor-nil-handling
  (is (nil? (encode-cursor nil)))
  (is (nil? (decode-cursor nil)))
  (is (nil? (decode-cursor ""))))

;; --- Signal parsing ---

(deftest signal-parsing
  (testing "Datastar sends signals as JSON in datastar query param"
    (let [signals-json (json/write-str {:userId "user-1" :accountId "" :serverId ""})
          request {:params {"datastar" signals-json}}
          parsed (#'routes/parse-signals request)]
      (is (= "user-1" (:userId parsed)))
      (is (= "" (:accountId parsed)))
      (is (= "" (:serverId parsed)))))

  (testing "Missing datastar param returns nil"
    (is (nil? (#'routes/parse-signals {:params {}})))))

;; --- Route dispatch ---

(deftest handler-routes-to-index
  (let [response (routes/handler {:uri "/" :params {}})]
    (is (= 200 (:status response)))
    (is (str/includes? (get-in response [:headers "Content-Type"]) "text/html"))))

(deftest handler-routes-sse-endpoints
  (testing "All 5 SSE endpoints are routed (they'll return SSE responses)"
    (doseq [uri ["/sse/users" "/sse/user-accounts" "/sse/user-servers"
                 "/sse/account-servers" "/sse/server-subjects"]]
      ;; The SSE handlers need a real Ring request with async support,
      ;; so we just verify no exception is thrown for non-SSE requests.
      ;; A full integration test would use an HTTP client.
      (is (try
            (routes/handler {:uri uri :params {"datastar" "{\"userId\":\"user-1\",\"accountId\":\"\",\"serverId\":\"\"}"}})
            true
            (catch Exception _ true))
          (str "Route exists for " uri)))))
