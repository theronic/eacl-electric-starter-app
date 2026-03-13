(ns electric-starter-app.routes
  (:require [clojure.data.json :as json]
            [clojure.tools.logging :as log]
            [datomic.api :as d]
            [electric-starter-app.data.config :refer [conn]]
            [electric-starter-app.data.seed :as seed]
            [electric-starter-app.eacl :refer [acl]]
            [electric-starter-app.explorer :as explorer]
            [electric-starter-app.view-state :as view-state]
            [electric-starter-app.views :as views]
            [ring.util.response :as response]
            [starfederation.datastar.clojure.adapter.ring :as ring-gen]
            [starfederation.datastar.clojure.api :as d*]))

(declare subject-panel-html
         server-stat-html
         resource-panel-html
         resource-panel-summary-html
         resource-group-html
         resource-node-html
         resource-section-html
         detail-panel-html)

(defn parse-signals
  [ring-request]
  (if-let [raw-signals (or (d*/get-signals ring-request)
                           (get-in ring-request [:params "datastar"])
                           (get-in ring-request [:query-params "datastar"]))]
    (let [signal-text (if (string? raw-signals) raw-signals (slurp raw-signals))]
      (json/read-str signal-text :key-fn keyword))
    {}))

(defn- patch-element!
  [sse selector html patch-mode]
  (d*/patch-elements! sse html {d*/selector selector
                                d*/patch-mode patch-mode}))

(defn- patch-panel!
  [sse selector html]
  (patch-element! sse selector html d*/pm-inner))

(defn- replace-element!
  [sse selector html]
  (patch-element! sse selector html d*/pm-outer))

(defn- patch-signals!
  [sse signal-map]
  (d*/patch-signals! sse (json/write-str signal-map)))

(defn- patch-signals-locked!
  [sse signal-map]
  (d*/lock-sse! sse
    (patch-signals! sse signal-map)))

(defn- sse-handler
  ([ring-request selector handler-fn]
   (sse-handler ring-request selector {} handler-fn))
  ([ring-request selector {:keys [on-close on-exception]} handler-fn]
   (ring-gen/->sse-response ring-request
     {ring-gen/on-open
      (fn [sse]
        (d*/with-open-sse sse
          (try
            (handler-fn sse ring-request)
            (catch Exception ex
              (log/error ex "SSE handler failed" (:uri ring-request))
              (when selector
                (patch-panel! sse selector
                  (views/panel-shell "Error"
                    [:div.error-block (or (ex-message ex) "Unexpected error.")])))))))
      ring-gen/on-close
      (fn [sse & args]
        (when on-close
          (apply on-close sse ring-request args)))
      ring-gen/on-exception
      (fn [sse ex ctx]
        (when on-exception
          (on-exception sse ring-request ex ctx))
        (ring-gen/default-on-exception sse ex ctx))})))

(defn- resource-type-param
  [ring-request]
  (some-> (get-in ring-request [:params "type"]) keyword))

(defn- parse-long-param
  [ring-request param-name default]
  (try
    (if-let [raw (get-in ring-request [:params param-name])]
      (Long/parseLong raw)
      default)
    (catch Exception _
      default)))

(defn- known-resource-type?
  [resource-type]
  (contains? (set explorer/resource-types) resource-type))

(defn- current-view-id
  [signals]
  (or (:viewId signals) "legacy-view"))

(defn- sync-view-context!
  [signals]
  (let [view-id     (current-view-id signals)
        subject-id  (explorer/current-subject-id signals)
        permission  (explorer/current-permission signals)]
    (view-state/sync-context! view-id subject-id permission)
    view-id))

(defn ensure-stream-view!
  [signals]
  (let [view-id (current-view-id signals)]
    (when-not (view-state/view-exists? view-id)
      (sync-view-context! signals))
    view-id))

(defn- ensure-view-counts!
  [db signals resource-types]
  (let [view-id (sync-view-context! signals)]
    (view-state/ensure-count-jobs! view-id resource-types (d/basis-t db))
    view-id))

(defn- current-view-count-payloads
  [view-id]
  (view-state/current-snapshot-payloads
    (view-state/ensure-view! view-id)))

(defn- subject-panel-handler
  [ring-request]
  (sse-handler ring-request "#subject-panel"
    (fn [sse request]
      (let [signals (parse-signals request)
            db      (d/db conn)]
        (patch-panel! sse "#subject-panel"
          (views/subject-panel
            {:current-subject (explorer/current-subject-id signals)
             :permission      (explorer/current-permission signals)
             :permissions     (explorer/available-permissions db)
             :quick-subjects  explorer/quick-subjects
             :user-page       (explorer/paged-known-users db acl signals)}))))))

(defn- subject-panel-html
  [db signals]
  (views/subject-panel
    {:current-subject (explorer/current-subject-id signals)
     :permission      (explorer/current-permission signals)
     :permissions     (explorer/available-permissions db)
     :quick-subjects  explorer/quick-subjects
     :user-page       (explorer/paged-known-users db acl signals)}))

(defn- server-stat-handler
  [ring-request]
  (sse-handler ring-request "#server-stat"
    (fn [sse _request]
      (patch-panel! sse "#server-stat" (server-stat-html (d/db conn))))))

(defn- server-stat-html
  [db]
  (let [profile (or (:seed/profile (seed/seed-state db)) seed/default-seed-profile)]
    (views/server-stat (explorer/total-server-count acl) profile)))

(defn- resource-panel-handler
  [ring-request]
  (sse-handler ring-request "#resource-panel"
    (fn [sse request]
      (let [signals (parse-signals request)
            db      (d/db conn)
            view-id (ensure-view-counts! db signals explorer/resource-types)]
        (d*/lock-sse! sse
          (patch-signals! sse (current-view-count-payloads view-id))
          (patch-panel! sse "#resource-panel"
            (resource-panel-html db signals)))))))

(defn- resource-panel-html
  [db signals]
  (views/resource-panel
    {:groups            (explorer/resource-panel-data db acl signals)
     :selected-resource (explorer/selected-resource signals)
     :subject-id        (explorer/current-subject-id signals)
     :permission        (explorer/current-permission signals)}))

(defn- resource-panel-summary-html
  [signals]
  (views/resource-panel-summary
    {:subject-id (explorer/current-subject-id signals)
     :permission (explorer/current-permission signals)}))

(defn- resource-group-html
  [db signals resource-type]
  (views/resource-group-fragment
    (explorer/selected-resource signals)
    (explorer/group-data db acl signals resource-type)))

(defn- resource-node-html
  [db signals resource-type resource-id depth]
  (when-let [node (explorer/resource-node-data db acl signals resource-type resource-id depth)]
    (views/resource-node-fragment
      (explorer/selected-resource signals)
      node)))

(defn- resource-section-html
  [db signals parent-type parent-id resource-type depth]
  (when-let [section (explorer/resource-section-data db acl signals parent-type parent-id resource-type depth)]
    (views/resource-section-fragment
      (explorer/selected-resource signals)
      section)))

(defn- resource-group-handler
  [ring-request]
  (let [resource-type (resource-type-param ring-request)]
    (when-not (known-resource-type? resource-type)
      (throw (ex-info "Unknown resource type for group route."
               {:resource-type resource-type})))
    (sse-handler ring-request (views/resource-group-selector resource-type)
      (fn [sse request]
        (let [signals (parse-signals request)
              db      (d/db conn)]
          (replace-element! sse
            (views/resource-group-selector resource-type)
            (resource-group-html db signals resource-type)))))))

(defn- resource-node-handler
  [ring-request]
  (let [resource-type (resource-type-param ring-request)
        resource-id   (get-in ring-request [:params "id"])
        depth         (parse-long-param ring-request "depth" 1)]
    (when-not (known-resource-type? resource-type)
      (throw (ex-info "Unknown resource type for node route."
               {:resource-type resource-type})))
    (let [selector (views/resource-node-selector {:type resource-type :id resource-id})]
      (sse-handler ring-request selector
        (fn [sse request]
          (let [signals (parse-signals request)
                db      (d/db conn)]
            (replace-element! sse selector
              (or (resource-node-html db signals resource-type resource-id depth)
                  (views/render-html
                    [:div.resource-node {:id (views/resource-node-dom-id {:type resource-type :id resource-id})}
                     [:div.error-block "Resource node could not be resolved."]])))))))))

(defn- resource-section-handler
  [ring-request]
  (let [parent-type   (some-> (get-in ring-request [:params "parentType"]) keyword)
        parent-id     (get-in ring-request [:params "parentId"])
        resource-type (some-> (get-in ring-request [:params "resourceType"]) keyword)
        depth         (parse-long-param ring-request "depth" 1)]
    (when-not (and (known-resource-type? parent-type)
                   (known-resource-type? resource-type))
      (throw (ex-info "Unknown resource type for section route."
               {:parent-type parent-type
                :resource-type resource-type})))
    (let [section-key (explorer/child-group-key {:type parent-type :id parent-id} resource-type)
          selector    (views/resource-section-selector section-key)]
      (sse-handler ring-request selector
        (fn [sse request]
          (let [signals (parse-signals request)
                db      (d/db conn)]
            (replace-element! sse selector
              (or (resource-section-html db signals parent-type parent-id resource-type depth)
                  (views/render-html
                    [:div.relationship-group {:id (views/resource-section-dom-id section-key)}
                     [:div.error-block "Resource section could not be resolved."]])))))))))

(defn- detail-handler
  [ring-request]
  (sse-handler ring-request "#detail-panel"
    (fn [sse request]
      (let [signals (parse-signals request)
            db      (d/db conn)]
        (patch-panel! sse "#detail-panel"
          (detail-panel-html db signals))))))

(defn- detail-panel-html
  [db signals]
  (views/detail-panel
    (assoc (explorer/resource-detail-data db acl signals)
      :current-subject (explorer/current-subject-id signals))))

(defn- context-handler
  [ring-request]
  (sse-handler ring-request nil
    (fn [sse request]
      (let [signals (parse-signals request)
            db      (d/db conn)]
        (let [view-id (ensure-view-counts! db signals explorer/resource-types)]
          (patch-signals-locked! sse (current-view-count-payloads view-id)))
        (patch-panel! sse "#server-stat" (server-stat-html db))
        (patch-panel! sse "#subject-panel" (subject-panel-html db signals))
        (patch-panel! sse "#resource-panel" (resource-panel-html db signals))
        (patch-panel! sse "#detail-panel" (detail-panel-html db signals))))))

(defn- select-context-handler
  [ring-request]
  (sse-handler ring-request nil
    (fn [sse request]
      (let [signals (parse-signals request)
            db      (d/db conn)]
        (let [view-id (ensure-view-counts! db signals explorer/resource-types)]
        (d*/lock-sse! sse
          (patch-signals! sse (current-view-count-payloads view-id))
          (patch-panel! sse "#subject-panel" (subject-panel-html db signals))
          (replace-element! sse
            (views/resource-panel-summary-selector)
            (resource-panel-summary-html signals))
          (doseq [resource-type explorer/resource-types]
            (replace-element! sse
              (views/resource-group-selector resource-type)
              (resource-group-html db signals resource-type)))
          (patch-panel! sse "#detail-panel" (detail-panel-html db signals))))))))

(defn- select-resource-handler
  [ring-request]
  (sse-handler ring-request nil
    (fn [sse request]
      (let [signals (parse-signals request)
            db      (d/db conn)]
        (patch-panel! sse "#resource-panel" (resource-panel-html db signals))
        (patch-panel! sse "#detail-panel" (detail-panel-html db signals))))))

(defn- resource-count-handler
  [ring-request]
  (let [resource-type (resource-type-param ring-request)]
    (when-not (known-resource-type? resource-type)
      (throw (ex-info "Unknown resource type for count route."
               {:resource-type resource-type})))
    (sse-handler ring-request nil
      (fn [sse request]
        (let [signals (parse-signals request)
              view-id (ensure-view-counts! (d/db conn) signals [resource-type])]
          (patch-signals-locked! sse
            (view-state/current-count-payload view-id resource-type)))))))

(defn- view-stream-handler
  [ring-request]
  (let [closed?   (atom false)
        stream-epoch (atom nil)
        signals   (parse-signals ring-request)
        view-id   (current-view-id signals)
        cleanup!  (fn []
                    (when (compare-and-set! closed? false true)
                      (view-state/unregister-stream! view-id @stream-epoch)))]
    (sse-handler ring-request nil
      {:on-close
       (fn [_sse _request & _args]
         (cleanup!))
       :on-exception
       (fn [_sse _request _ex _ctx]
         (cleanup!))}
      (fn [sse request]
        (let [signals (parse-signals request)
              view-id (ensure-stream-view! signals)]
          (reset! stream-epoch (view-state/register-stream! view-id sse))
          (view-state/ensure-count-jobs! view-id explorer/resource-types (d/basis-t (d/db conn)))
          (while (and (not @closed?)
                      (view-state/stream-current? view-id @stream-epoch)
                      (view-state/view-live? view-id))
            (Thread/sleep 250))
          (cleanup!))))))

(defn- view-heartbeat-handler
  [ring-request]
  (let [view-id (or (get-in ring-request [:params "viewId"])
                    (get-in ring-request [:query-params "viewId"]))]
    (when view-id
      (view-state/touch-view! view-id))
    (-> (response/response "")
        (response/status 204)
        (response/header "Cache-Control" "no-store"))))

(defn- schema-graph-handler
  [ring-request]
  (sse-handler ring-request "#schema-graph-shell"
    (fn [sse _request]
      (let [panel-data (explorer/schema-panel-data (d/db conn))]
        (d*/lock-sse! sse
          (patch-panel! sse "#schema-graph-shell" (views/schema-graph-panel panel-data))
          (d*/execute-script! sse
            (str "window.EaclSchemaGraph.render('schema-graph-canvas', "
                 (json/write-str (select-keys panel-data [:nodes :links]))
                 ");")))))))

(defn handler
  [ring-request]
  (case (:uri ring-request)
    "/sse/subject-panel"    (subject-panel-handler ring-request)
    "/sse/context"          (context-handler ring-request)
    "/sse/select-context"   (select-context-handler ring-request)
    "/sse/view-stream"      (view-stream-handler ring-request)
    "/view-heartbeat"       (view-heartbeat-handler ring-request)
    "/sse/server-stat"      (server-stat-handler ring-request)
    "/sse/resource-panel"   (resource-panel-handler ring-request)
    "/sse/resource-group"   (resource-group-handler ring-request)
    "/sse/resource-node"    (resource-node-handler ring-request)
    "/sse/resource-section" (resource-section-handler ring-request)
    "/sse/resource-count"   (resource-count-handler ring-request)
    "/sse/select-resource"  (select-resource-handler ring-request)
    "/sse/detail"           (detail-handler ring-request)
    "/sse/schema-graph"     (schema-graph-handler ring-request)
    (-> (response/resource-response "index.html"
          {:root "public/electric_starter_app"})
        (response/content-type "text/html"))))
