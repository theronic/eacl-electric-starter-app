(ns electric-starter-app.view-state
  (:require [clojure.data.json :as json]
            [clojure.tools.logging :as log]
            [electric-starter-app.eacl :as authz :refer [acl]]
            [electric-starter-app.explorer :as explorer]
            [starfederation.datastar.clojure.api :as d*])
  (:import [java.util.concurrent Executors ThreadFactory]))

(defonce !views
  (atom {}))

(def stale-view-ttl-ms 15000)

(defonce ^:private count-worker-pool
  (let [thread-count (max 2 (min 8 (.availableProcessors (Runtime/getRuntime))))]
    (Executors/newFixedThreadPool
      thread-count
      (reify ThreadFactory
        (newThread [_ runnable]
          (doto (Thread. ^Runnable runnable)
            (.setName (str "eacl-count-worker-" (random-uuid)))
            (.setDaemon true)))))))

(defn- now-ms
  []
  (System/currentTimeMillis))

(defn- default-count-entry
  []
  {:generation 0
   :basis-t    nil
   :job-id     nil
   :job        nil
   :snapshot   {:count  nil
                :status "pending"
                :time   nil}})

(defn- default-counts
  []
  (into {}
    (map (fn [resource-type]
           [resource-type (default-count-entry)]))
    explorer/resource-types))

(defn- default-view
  []
  {:subject-id "user-1"
   :permission :view
   :heartbeat-ms (now-ms)
   :stream     nil
   :counts     (default-counts)})

(defn ensure-view!
  [view-id]
  (let [view-id' (or view-id "legacy-view")]
    (or (get @!views view-id')
        (get (swap! !views
               #(if (contains? % view-id')
                  %
                  (assoc % view-id' (default-view))))
          view-id'))))

(defn view-exists?
  [view-id]
  (contains? @!views (or view-id "legacy-view")))

(defn current-stream-epoch
  [view-id]
  (get-in @!views [(or view-id "legacy-view") :stream :epoch]))

(defn stream-current?
  [view-id epoch]
  (= epoch (current-stream-epoch view-id)))

(defn view-live?
  [view-id]
  (when-let [view (get @!views (or view-id "legacy-view"))]
    (>= (long (or (:heartbeat-ms view) 0))
        (- (now-ms) stale-view-ttl-ms))))

(defn reap-stale-views!
  []
  (let [cutoff (- (now-ms) stale-view-ttl-ms)]
    (swap! !views
      (fn [views]
        (reduce-kv
          (fn [next-views view-id view]
            (if (< (long (or (:heartbeat-ms view) 0)) cutoff)
              (do
                (doseq [[_ entry] (:counts view)]
                  (cancel-job! (:job entry)))
                next-views)
              (assoc next-views view-id view)))
          {}
          views)))))

(defn touch-view!
  [view-id]
  (let [view-id' (or view-id "legacy-view")]
    (swap! !views update view-id'
      (fn [view]
        (assoc (or view (default-view))
          :heartbeat-ms (now-ms))))
    (reap-stale-views!)))

(defn- count-entry
  [view resource-type]
  (or (get-in view [:counts resource-type])
      (default-count-entry)))

(defn- count-keys
  [resource-type]
  (select-keys (get explorer/group-signal-map resource-type)
    [:count :count-status :count-time]))

(defn count-snapshot->payload
  [resource-type {:keys [count status time]}]
  (let [{count-key :count
         status-key :count-status
         time-key :count-time} (count-keys resource-type)]
    {(name count-key)  count
     (name status-key) status
     (name time-key)   time}))

(defn current-snapshot-payloads
  [view]
  (reduce (fn [payloads resource-type]
            (merge payloads
              (count-snapshot->payload resource-type
                (:snapshot (count-entry view resource-type)))))
    {}
    explorer/resource-types))

(defn- patch-sse!
  [sse payload]
  (when (seq payload)
    (d*/lock-sse! sse
      (d*/patch-signals! sse (json/write-str payload)))))

(defn replay-view!
  [view-id]
  (let [{:keys [stream] :as view} (ensure-view! view-id)]
    (when-let [sse (:sse stream)]
      (patch-sse! sse (current-snapshot-payloads view)))))

(defn- cancelled?
  [cancelled-flag]
  (boolean (and cancelled-flag @cancelled-flag)))

(defn- cancel-job!
  [{:keys [cancelled? future]}]
  (when cancelled?
    (reset! cancelled? true))
  (when future
    (.cancel future true)))

(defn- cancel-count-entry
  [entry]
  (cancel-job! (:job entry))
  (assoc entry :job-id nil :job nil))

(defn- reset-count-entry-for-basis
  [entry basis-t]
  (-> (or entry (default-count-entry))
      (cancel-count-entry)
      (update :generation #(inc (long (or % 0))))
      (assoc :basis-t basis-t)
      (assoc :snapshot {:count nil
                        :status "pending"
                        :time nil})))

(defn cancel-view-jobs!
  [view-id]
  (swap! !views update view-id
    (fn [view]
      (when view
        (update view :counts
          (fn [counts]
            (into {}
              (map (fn [[resource-type entry]]
                     [resource-type (cancel-count-entry entry)]))
              counts)))))))

(defn unregister-stream!
  ([view-id]
   (unregister-stream! view-id nil))
  ([view-id epoch]
   (swap! !views update view-id
     (fn [view]
       (when view
         (let [current-epoch (get-in view [:stream :epoch])]
           (if (and epoch current-epoch (not= epoch current-epoch))
             view
             (-> view
                 (assoc :stream nil)
                 (update :counts
                   (fn [counts]
                     (into {}
                       (map (fn [[resource-type entry]]
                              (let [entry' (cancel-count-entry entry)
                                    status (get-in entry' [:snapshot :status])]
                                [resource-type
                                 (if (= "done" status)
                                   entry'
                                   (assoc entry'
                                     :snapshot {:count nil
                                                :status "pending"
                                                :time nil}))])))
                       counts)))))))))))

(defn register-stream!
  [view-id sse]
  (let [view-id' (or view-id "legacy-view")]
    (touch-view! view-id')
    (let [epoch (-> (swap! !views
                      (fn [views]
                        (let [view  (or (get views view-id') (default-view))
                              epoch (inc (long (or (get-in view [:stream :epoch]) 0)))]
                          (assoc views view-id' (assoc view :stream {:epoch epoch :sse sse})))))
                    (get-in [view-id' :stream :epoch]))]
      (replay-view! view-id')
      epoch)))

(defn current-context
  [view-id]
  (let [{:keys [subject-id permission]} (ensure-view! view-id)]
    {:subject-id subject-id
     :permission permission}))

(defn sync-context!
  [view-id subject-id permission]
  (let [view-id'    (or view-id "legacy-view")
        subject-id' (or subject-id "user-1")
        permission' (or permission :view)]
    (touch-view! view-id')
    (swap! !views
      (fn [views]
        (let [view    (or (get views view-id') (default-view))
              changed? (or (not= subject-id' (:subject-id view))
                           (not= permission' (:permission view)))]
          (if-not changed?
            (assoc views view-id' view)
            (let [counts' (into {}
                            (map (fn [[resource-type entry]]
                                   (cancel-job! (:job entry))
                                   [resource-type
                                    (-> entry
                                        (assoc :generation (inc (long (or (:generation entry) 0))))
                                        (assoc :basis-t nil)
                                        (assoc :job-id nil :job nil)
                                        (assoc :snapshot {:count nil
                                                          :status "pending"
                                                          :time nil}))]))
                            (:counts view))]
              (assoc views view-id'
                (assoc view
                  :subject-id subject-id'
                  :permission permission'
                  :counts counts')))))))
    (replay-view! view-id')))

(defn- current-count-state
  [view-id resource-type]
  (let [view (ensure-view! view-id)]
    (count-entry view resource-type)))

(defn- same-job?
  [view-id resource-type generation job-id]
  (let [entry (current-count-state view-id resource-type)]
    (and (= generation (:generation entry))
         (= job-id (:job-id entry)))))

(defn publish-count-snapshot!
  [view-id resource-type generation job-id basis-t snapshot]
  (let [payload (count-snapshot->payload resource-type snapshot)]
    (let [updated? (atom false)
          view     (get (swap! !views
                         (fn [views]
                           (let [entry (get-in views [view-id :counts resource-type])]
                             (if (and (= generation (:generation entry))
                                      (= job-id (:job-id entry)))
                               (do
                                 (reset! updated? true)
                                 (-> views
                                     (assoc-in [view-id :counts resource-type :basis-t] basis-t)
                                     (assoc-in [view-id :counts resource-type :snapshot] snapshot)))
                               views))))
                     view-id)
          sse      (get-in view [:stream :sse])]
      (when @updated?
        (when sse
          (patch-sse! sse payload))
        true))))

(defn launch-count-job!
  [view-id resource-type basis-t]
  (let [view-id' (or view-id "legacy-view")
        {:keys [subject-id permission]} (current-context view-id')
        generation (long (or (:generation (current-count-state view-id' resource-type)) 0))
        job-id     (str (random-uuid))
        cancelled-flag (atom false)
        count-query {:subject       (authz/->user subject-id)
                     :permission    permission
                     :resource/type resource-type}
        worker (.submit count-worker-pool
                 ^Runnable
                 (fn []
                   (try
                     (publish-count-snapshot! view-id' resource-type generation job-id basis-t
                       {:count nil
                        :status "loading"
                        :time nil})
                     (loop [cursor-token nil
                            total        0
                            limit        250
                            elapsed      0
                            seen-cursors #{}]
                       (when-not (cancelled? cancelled-flag)
                         (let [{:keys [count error cursor time]}
                               (explorer/try-count-resources acl
                                 (cond-> (assoc count-query :limit limit)
                                   cursor-token (assoc :cursor cursor-token)))
                               elapsed'    (+ elapsed (or time 0))
                               next-cursor cursor
                               repeated?   (and next-cursor
                                                (or (= next-cursor cursor-token)
                                                    (contains? seen-cursors next-cursor)))]
                           (cond
                             error
                             (publish-count-snapshot! view-id' resource-type generation job-id basis-t
                               {:count nil
                                :status "error"
                                :time (explorer/human-duration elapsed')})

                             repeated?
                             (if (zero? count)
                               (publish-count-snapshot! view-id' resource-type generation job-id basis-t
                                 {:count (+ total count)
                                  :status "done"
                                  :time (explorer/human-duration elapsed')})
                               (do
                                 (log/error "Resource count cursor stopped advancing"
                                   {:view-id view-id'
                                    :resource-type resource-type
                                    :subject-id subject-id
                                    :permission permission
                                    :cursor next-cursor
                                    :count count
                                    :total (+ total count)})
                                 (publish-count-snapshot! view-id' resource-type generation job-id basis-t
                                   {:count nil
                                    :status "error"
                                    :time (explorer/human-duration elapsed')})))

                             next-cursor
                             (do
                               (publish-count-snapshot! view-id' resource-type generation job-id basis-t
                                 {:count (+ total count)
                                  :status "loading"
                                  :time (explorer/human-duration elapsed')})
                               (recur next-cursor
                                 (+ total count)
                                 (min 5000 (* 2 limit))
                                 elapsed'
                                 (conj seen-cursors next-cursor)))

                             :else
                             (publish-count-snapshot! view-id' resource-type generation job-id basis-t
                               {:count (+ total count)
                                :status "done"
                                :time (explorer/human-duration elapsed')})))))
                     (catch InterruptedException _
                       nil)
                     (catch Exception ex
                       (when-not (cancelled? cancelled-flag)
                         (log/error ex "Resource count worker failed"
                           {:view-id view-id'
                            :resource-type resource-type
                            :subject-id subject-id
                            :permission permission})
                         (publish-count-snapshot! view-id' resource-type generation job-id basis-t
                           {:count nil
                            :status "error"
                            :time nil}))))))]
    (swap! !views update-in [view-id' :counts resource-type]
      (fn [entry]
        (let [entry' (or entry (default-count-entry))]
          (cancel-job! (:job entry'))
          (assoc entry'
            :basis-t basis-t
            :job-id job-id
            :job {:cancelled? cancelled-flag
                  :future     worker}
            :snapshot {:count nil
                       :status "loading"
                       :time nil}))))
    (replay-view! view-id')
    job-id))

(defn ensure-count-jobs!
  [view-id resource-types current-basis-t]
  (doseq [resource-type resource-types]
    (let [{entry-basis-t :basis-t} (current-count-state view-id resource-type)
          stale? (and (some? current-basis-t)
                      (not= entry-basis-t current-basis-t))]
      (when stale?
        (swap! !views update-in [view-id :counts resource-type]
          reset-count-entry-for-basis current-basis-t))
      (let [{:keys [job snapshot]} (current-count-state view-id resource-type)
            status (:status snapshot)]
        (when (and (nil? job)
                   (not (#{"done" "error"} status)))
          (launch-count-job! view-id resource-type current-basis-t))))))

(defn current-count-payload
  [view-id resource-type]
  (count-snapshot->payload resource-type
    (:snapshot (current-count-state view-id resource-type))))

(defn reset-views!
  []
  (doseq [view-id (keys @!views)]
    (cancel-view-jobs! view-id))
  (reset! !views {}))
