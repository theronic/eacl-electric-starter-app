(ns electric-starter-app.routes
  (:require [ring.util.response :as response]
            [clojure.tools.logging :as log]
            [clojure.data.json :as json]
            [starfederation.datastar.clojure.api :as d*]
            [starfederation.datastar.clojure.adapter.ring :as ring-gen]
            [electric-starter-app.views :as views]
            [electric-starter-app.data.config :refer [conn]]
            [electric-starter-app.eacl :refer [acl ->user ->account ->server]]
            [eacl.core :as eacl]
            [datomic.api :as d])
  (:import [java.util Base64]))

;; --- Helpers ---

(defn- now [] (System/nanoTime))

(defn- parse-signals [ring-request]
  (when-let [ds (get-in ring-request [:params "datastar"])]
    (json/read-str ds :key-fn keyword)))

(defn- decode-cursor [s]
  (when (and s (seq s))
    (clojure.edn/read-string (String. (.decode (Base64/getUrlDecoder) ^String s) "UTF-8"))))


(defn- try-lookup-resources [acl qry]
  (let [start-time (now)]
    (try
      (let [result (eacl/lookup-resources acl qry)]
        (assoc result :time (- (now) start-time)))
      (catch Exception ex
        (log/error ex "try-lookup-resources failed" qry)
        {:data [] :error (ex-message ex) :cursor nil :time (- (now) start-time)}))))

(defn- lookup-users-with-accounts [db acl]
  (try
    (->> (eacl/read-relationships acl {:subject/type  :user
                                       :resource/type :account})
         (map (comp :id :subject))
         (distinct)
         (map (fn [obj-id] [:eacl/id obj-id]))
         (d/pull-many db '[*]))
    (catch Exception ex
      (log/error ex "lookup-users-with-accounts failed")
      [])))

(defn- count-servers [db]
  (or (d/q '[:find (count ?server) .
             :where [?server :server/name]]
        db) 0))

(defn- hydrate-resources [db data]
  (->> data
       (map #(vector :eacl/id (:id %)))
       (d/pull-many db '[:db/id :eacl/id :server/name])))

;; --- SSE wrapper ---

(defn- sse-handler [ring-request handler-fn]
  (ring-gen/->sse-response ring-request
    {ring-gen/on-open
     (fn [sse-gen]
       (try
         (handler-fn sse-gen ring-request)
         (catch Exception ex
           (log/error ex "SSE handler error")
           (d*/patch-elements! sse-gen
             (str "<div><p style='color:red'>Error: " (ex-message ex) "</p></div>"))
           (d*/close-sse! sse-gen))))}))

;; --- Streaming count helper ---

(defn- stream-count!
  "Progressively streams a resource count into a span element via SSE.
   Calls count-resources in batches with increasing limits, sending each
   intermediate total as a patch-elements! update."
  [sse-gen count-element-id acl count-query]
  (try
    (loop [total 0, cursor nil, limit 1000]
      (let [qry    (cond-> (assoc count-query :limit limit)
                     cursor (assoc :cursor cursor))
            result (eacl/count-resources acl qry)
            cnt    (:count result)
            cur    (:cursor result)
            new-total (+ total cnt)]
        (d*/patch-elements! sse-gen (views/count-element count-element-id new-total))
        (if (< cnt limit)
          new-total
          (recur new-total cur (min 50000 (long (* limit 1.5)))))))
    (catch Exception ex
      (log/error ex "stream-count! failed" count-query))))

;; --- Panel 1: Users (offset pagination) ---

(defn- sse-users-handler [ring-request]
  (sse-handler ring-request
    (fn [sse-gen request]
      (let [signals       (parse-signals request)
            user-id       (or (:userId signals) "user-1")
            page          (Integer/parseInt (or (get-in request [:params "page"]) "1"))
            page-size     50
            db            (d/db conn)
            all-users     (lookup-users-with-accounts db acl)
            sorted        (sort-by :db/id all-users)
            total         (count sorted)
            offset        (* page-size (dec page))
            paginated     (->> sorted (drop offset) (take page-size))
            total-servers (count-servers db)]
        (log/info "SSE /sse/users: page=" page "total=" total)
        (d*/patch-elements! sse-gen
          (views/users-panel paginated page total user-id total-servers))
        (d*/close-sse! sse-gen)))))

;; --- Panel 2: User Accounts (cursor pagination) ---

(defn- sse-user-accounts-handler [ring-request]
  (sse-handler ring-request
    (fn [sse-gen request]
      (let [signals    (parse-signals request)
            user-id    (or (:userId signals) "user-1")
            cursor-str (get-in request [:params "cursor"])
            cursor     (decode-cursor cursor-str)
            db         (d/db conn)
            result     (try-lookup-resources acl
                         (cond-> {:subject       (->user user-id)
                                  :permission    :admin
                                  :resource/type :account
                                  :limit         50}
                           cursor (assoc :cursor cursor)))
            hydrated   (hydrate-resources db (:data result))]
        (log/info "SSE /sse/user-accounts: user=" user-id "results=" (count hydrated))
        (d*/patch-elements! sse-gen
          (views/user-accounts-panel hydrated
            cursor-str (:cursor result) (:time result)
            (:accountId signals) user-id
            "/sse/user-accounts"))
        ;; Stream total count
        (stream-count! sse-gen "panel-user-accounts-count" acl
          {:subject       (->user user-id)
           :permission    :admin
           :resource/type :account})
        (d*/close-sse! sse-gen)))))

;; --- Panel 3: User Servers (cursor pagination) ---

(defn- sse-user-servers-handler [ring-request]
  (sse-handler ring-request
    (fn [sse-gen request]
      (let [signals    (parse-signals request)
            user-id    (or (:userId signals) "user-1")
            cursor-str (get-in request [:params "cursor"])
            cursor     (decode-cursor cursor-str)
            db         (d/db conn)
            result     (try-lookup-resources acl
                         (cond-> {:subject       (->user user-id)
                                  :permission    :view
                                  :resource/type :server
                                  :limit         50}
                           cursor (assoc :cursor cursor)))
            hydrated   (hydrate-resources db (:data result))]
        (log/info "SSE /sse/user-servers: user=" user-id "results=" (count hydrated))
        (d*/patch-elements! sse-gen
          (views/user-servers-panel hydrated
            cursor-str (:cursor result) (:time result)
            (:serverId signals) user-id
            "/sse/user-servers"))
        ;; Stream total count
        (stream-count! sse-gen "panel-user-servers-count" acl
          {:subject       (->user user-id)
           :permission    :view
           :resource/type :server})
        (d*/close-sse! sse-gen)))))

;; --- Panel 4: Account Servers (cursor pagination) ---

(defn- sse-account-servers-handler [ring-request]
  (sse-handler ring-request
    (fn [sse-gen request]
      (let [signals    (parse-signals request)
            account-id (:accountId signals)
            cursor-str (get-in request [:params "cursor"])
            cursor     (decode-cursor cursor-str)
            db         (d/db conn)]
        (if (or (nil? account-id) (= "" account-id))
          (do (d*/patch-elements! sse-gen (views/empty-panel "panel-account-servers" "Select an account"))
              (d*/close-sse! sse-gen))
          (let [result   (try-lookup-resources acl
                           (cond-> {:subject       (->account account-id)
                                    :permission    :view
                                    :resource/type :server
                                    :limit         50}
                             cursor (assoc :cursor cursor)))
                hydrated (hydrate-resources db (:data result))]
            (log/info "SSE /sse/account-servers: account=" account-id "results=" (count hydrated))
            (d*/patch-elements! sse-gen
              (views/account-servers-panel hydrated
                cursor-str (:cursor result) (:time result)
                (:serverId signals) account-id
                "/sse/account-servers"))
            ;; Stream total count
            (stream-count! sse-gen "panel-account-servers-count" acl
              {:subject       (->account account-id)
               :permission    :view
               :resource/type :server})
            (d*/close-sse! sse-gen)))))))

;; --- Panel 5: Server Subjects (no pagination) ---

(defn- sse-server-subjects-handler [ring-request]
  (sse-handler ring-request
    (fn [sse-gen request]
      (let [signals   (parse-signals request)
            server-id (:serverId signals)
            user-id   (or (:userId signals) "user-1")]
        (if (or (nil? server-id) (= "" server-id))
          (do (d*/patch-elements! sse-gen (views/empty-panel "panel-server-subjects" "Select a server"))
              (d*/close-sse! sse-gen))
          (let [subjects (->> (eacl/lookup-subjects acl
                                {:resource     (->server server-id)
                                 :permission   :view
                                 :subject/type :user})
                              (:data))]
            (log/info "SSE /sse/server-subjects: server=" server-id "subjects=" (count subjects))
            (d*/patch-elements! sse-gen
              (views/server-subjects-panel subjects user-id server-id))
            (d*/close-sse! sse-gen)))))))

;; --- Router ---

(defn handler [ring-request]
  (case (:uri ring-request)
    "/sse/users"           (sse-users-handler ring-request)
    "/sse/user-accounts"   (sse-user-accounts-handler ring-request)
    "/sse/user-servers"    (sse-user-servers-handler ring-request)
    "/sse/account-servers" (sse-account-servers-handler ring-request)
    "/sse/server-subjects" (sse-server-subjects-handler ring-request)
    (-> (response/resource-response "index.html"
          {:root "public/electric_starter_app"})
        (response/content-type "text/html"))))
