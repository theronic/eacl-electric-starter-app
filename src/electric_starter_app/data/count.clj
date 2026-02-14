(ns electric-starter-app.data.count
  (:require [missionary.core :as m]
            [hyperfiddle.electric3 :as e]
            [eacl.core :as eacl])
  (:import (java.util UUID)))                               ; temp.

(comment
  (require '[electric-starter-app.data.config :refer [conn]])
  (require '[electric-starter-app.eacl :refer [acl ->user ->server]])
  (require '[eacl.datomic.impl.indexed :as impl])
  (require '[datomic.api :as d])

  (let [db       (d/db conn)
        user-id  "user-1"
        user-ent (d/entity db [:eacl/id user-id])
        page1    (impl/count-resources db {:subject       (->user (:db/id user-ent))
                                           :permission    :view
                                           :resource/type :server
                                           :limit         100
                                           :cursor        nil})
        page2    (impl/count-resources db {:subject       (->user (:db/id user-ent))
                                           :permission    :view
                                           :resource/type :server
                                           :limit         100
                                           :cursor        (:cursor page1)})]
    ; ok looks like the core implementation is not cursor back to right ID
    [page1 page2])

  (let [user-id     "user-1"

        page1       (eacl/count-resources acl {:subject       (->user user-id)
                                               :permission    :view
                                               :resource/type :server
                                               :limit         100
                                               :cursor        nil})

        next-cursor {:resource (->server (get-in page1 [:cursor :resource :id]))}

        _           (prn 'type (:type (:resource (:cursor page1))))
        _           (prn 'next-cursor next-cursor)

        page2       (eacl/count-resources acl {:subject       (->user user-id)
                                               :permission    :view
                                               :resource/type :server
                                               :limit         100
                                               :cursor        {:resource (->server (get-in page1 [:cursor :resource :id]))}})]


    [page1
     (:count page1)
     page2
     (:count page2)]))


;(def uuids (repeatedly 10000 #(UUID/randomUUID)))

;(def uuid-index
;  (loop [uuids uuids
;         index  {}]
;    (if (seq uuids)
;      (recur (rest uuids) (assoc index (first uuids) (rest uuids)))
;      index)))

(require '[eacl.datomic.impl.indexed :as impl])             ; using EACL internals for now.
(require '[datomic.api :as d])

(defn api
  [db filters]                                              ; filters includes limit.
  {:pre [(pos? (:limit filters))]}                          ; EACL allows :limit -1, but we want a finite limit here.
  (m/via m/blk (impl/count-resources db filters)))

;(defn pages
;  ([db filters] (pages db filters nil))
;  ([db filters cursor]
;   (let [page-limit 10000]                                  ; watch out limit from filters can be negative.
;     (m/ap
;       (loop [acc 0
;              cursor cursor]
;         (let [{:as         page
;                page-count  :count
;                next-cursor :cursor} (m/? (api db
;                                            (assoc filters
;                                              :limit page-limit
;                                              :cursor cursor)))
;               total (+ acc page-count)]
;           (if (< page-count page-limit)                    ; count of 0 signals end of stream. note limit can be -1.
;             total                                     ; should we yield total' here?
;             (m/amb total                              ; should we yield total'?
;               (recur total next-cursor)))))))))                  ;; otherwise, emit the page and stop

;(defn pages
;  ([db filters] (pages db filters nil 0))
;  ([db filters cursor acc]
;   (let [page-limit 10000]
;     (m/ap
;       (loop [cursor cursor
;              acc acc]
;         (let [{:as         page
;                page-count  :count
;                next-cursor :cursor} (m/? (api db
;                                            (assoc filters
;                                              :limit page-limit
;                                              :cursor cursor)))
;               next-acc (+ acc page-count)]
;           (prn 'page-count page-count 'next-acc next-acc)
;           (if (< page-count page-limit)
;             next-acc
;             (m/amb next-acc
;               (recur next-cursor next-acc)))))))))

;(defn pages
;  ([db filters] (pages db filters nil 0))
;  ([db filters cursor acc]
;   (let [page-limit 10000]
;     (m/ap
;       (m/amb acc
;         (loop [cursor cursor
;                acc acc]
;           (let [{:as         page
;                  page-count  :count
;                  next-cursor :cursor} (m/? (api db
;                                              (assoc filters
;                                                :limit page-limit
;                                                :cursor cursor)))
;                 next-acc (+ acc page-count)]
;             ;(prn 'page-count page-count 'next-acc next-acc)
;             (if (< page-count page-limit)
;               next-acc
;               (m/amb next-acc
;                 (recur next-cursor next-acc))))))))))

(defn round-up-to-1000 [n]
  (long (* 1000 (Math/ceil (/ n 1000.0)))))

(defn pages
  ([db filters] (pages db filters nil))
  ([db filters cursor]
   (let [page-limit (or (:limit filters) 1000)]
     (m/ap
       (loop [limit  page-limit
              cursor cursor]
         (let [{:as         page
                page-count  :count
                next-cursor :cursor} (m/? (api db
                                            (assoc filters
                                              :limit limit
                                              :cursor cursor)))]
           (if (< page-count page-limit)                    ; <== termination logic here
             page-count
             (m/amb page-count
               (recur
                 (min (round-up-to-1000 (* limit 1.5)) 50000) ; max out at 50k limit.
                 next-cursor)))))))))

;(defn count-thing [db user-eid]
;  (->>
;    (m/seed [100 200 300])
;    (pages db {:subject       (->user user-eid)
;               :permission    :view
;               :resource/type :server})
;    (m/relieve {})
;    (e/input)))

(comment

  (->>
    (m/ap (let [x (m/?> (m/seed [100 200 300]))]
            (m/? (m/sleep 500 x))))
    (m/reductions + 0)
    (m/relieve {})
    (m/?))

  (let [begin  (System/currentTimeMillis)
        ;; create a flow of values generated by asynchronous tasks
        inputs (repeat 1000 (m/via m/cpu "hi"))             ;; a task has no identity, it can be reused
        values (m/ap
                 (let [flow (m/seed inputs)                 ;; create a flow of tasks to execute
                       task (m/?> ##Inf flow)]              ;; from here, fork on every task in **parallel**
                   (m/? task)))                             ;; get a forked task value when available

        ;; drain the flow of values and count them
        n      (m/?                                         ;; tasks are executed, and flow is consume here!
                 (m/reduce (fn [acc v])
                   (assert (= "hi" v))
                   (inc acc))
                 0 values)]
    (println "Read" n "msgs in" (- (System/currentTimeMillis) begin) "ms"))

  (->>
    (m/seed [100 200 300])
    (m/reductions + 0)
    (m/relieve {}))

  (m/seed [1 2 3])
  (m/? (m/reduce conj (m/zip vector (m/seed (range 3)) (m/seed [:a :b :c]))))
  (m/? (m/reduce + (m/eduction (map inc) (m/seed [1 2 3]))))

  (time (let [db       (d/db conn)
              user-ent (d/entity db [:eacl/id "super-user"])]
          (m/? (->> (pages db {:subject       (->user (:db/id user-ent))
                               :permission    :view
                               :resource/type :server})
                 (m/eduction)
                 (m/reduce +)))))
  ; Elapsed time: 2778ms
  => 801920)

(comment
  (m/? (api (d/db conn) nil))
  (m/? (->> (pages acl
              {:subject       (->user (:db/id user-ent))
               :permission    :view
               :resource/type :server})))

  (def *page1 (m/? (api (d/db conn) {:subject       (->user (:db/id (d/entity (d/db conn) [:eacl/id "super-user"])))
                                     :permission    :view
                                     :resource/type :server
                                     :limit         100})))

  (def *page2 (m/? (api (d/db conn) {:subject       (->user (:db/id (d/entity (d/db conn) [:eacl/id "super-user"])))
                                     :permission    :view
                                     :resource/type :server
                                     :limit         100
                                     :cursor        (:cursor *page1)})))

  (def *page3 (m/? (api (d/db conn) {:subject       (->user (:db/id (d/entity (d/db conn) [:eacl/id "super-user"])))
                                     :permission    :view
                                     :resource/type :server
                                     :limit         100
                                     :cursor        (:cursor *page2)})))

  (def *page3 (m/? (api (d/db conn) {:subject       (->user (:db/id (d/entity (d/db conn) [:eacl/id "super-user"])))
                                     :permission    :view
                                     :resource/type :server
                                     :limit         -1
                                     :cursor        (:cursor *page2)})))

  [*page1 *page2 *page3]

  (let [db       (d/db conn)
        user-ent (d/entity db [:eacl/id "user-1"])]
    (m/? (->> (pages acl {:subject       (->user (:db/id user-ent))
                          :permission    :view
                          :resource/type :server}))))
  ;(m/eduction identity))))

  (time (let [db       (d/db conn)
              user-ent (d/entity db [:eacl/id "super-user"])]
          (m/? (->> (pages db {:subject       (->user (:db/id user-ent))
                               :permission    :view
                               :resource/type :server})
                 (m/eduction)
                 (m/reduce +))))))