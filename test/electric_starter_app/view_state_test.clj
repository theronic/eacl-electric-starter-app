(ns electric-starter-app.view-state-test
  (:require [clojure.test :refer [deftest is testing use-fixtures]]
            [electric-starter-app.explorer :as explorer]
            [electric-starter-app.view-state :as view-state]))

(use-fixtures :each
  (fn [test-fn]
    (view-state/reset-views!)
    (test-fn)
    (view-state/reset-views!)))

(deftest sync-context-defaults-to-user-one
  (view-state/ensure-view! "view-1")
  (is (= {:subject-id "user-1" :permission :view}
         (view-state/current-context "view-1"))))

(deftest sync-context-resets-count-snapshots-and-generations
  (view-state/sync-context! "view-1" "super-user" :view)
  (view-state/sync-context! "view-1" "user-1" :admin)
  (let [view  (get @view-state/!views "view-1")
        entry (get-in view [:counts :server])]
    (is (= "user-1" (:subject-id view)))
    (is (= :admin (:permission view)))
    (is (= 2 (:generation entry)))
    (is (= {:count nil :status "pending" :time nil}
           (:snapshot entry)))))

(deftest register-and-unregister-stream-use-epoch-ownership
  (view-state/ensure-view! "view-1")
  (with-redefs [view-state/replay-view! (fn [_] nil)]
    (let [epoch-1 (view-state/register-stream! "view-1" :sse-a)
          epoch-2 (view-state/register-stream! "view-1" :sse-b)]
      (view-state/unregister-stream! "view-1" epoch-1)
      (is (= :sse-b (get-in @view-state/!views ["view-1" :stream :sse])))
      (view-state/unregister-stream! "view-1" epoch-2)
      (is (nil? (get-in @view-state/!views ["view-1" :stream]))))))

(deftest stream-current-and-view-live-follow-latest-registration
  (view-state/ensure-view! "view-1")
  (with-redefs [view-state/replay-view! (fn [_] nil)]
    (let [epoch-1 (view-state/register-stream! "view-1" :sse-a)
          epoch-2 (view-state/register-stream! "view-1" :sse-b)]
      (is (false? (view-state/stream-current? "view-1" epoch-1)))
      (is (true? (view-state/stream-current? "view-1" epoch-2)))
      (is (true? (view-state/view-live? "view-1"))))))

(deftest current-count-payload-mirrors-latest-snapshot
  (view-state/ensure-view! "view-1")
  (swap! view-state/!views assoc-in ["view-1" :counts :server :snapshot]
    {:count 120 :status "done" :time "4.05ms"})
  (is (= {"countServer" 120
          "countServerStatus" "done"
          "countServerTime" "4.05ms"}
         (view-state/current-count-payload "view-1" :server))))

(deftest ensure-count-jobs-restarts-done-counts-when-basis-changes
  (view-state/ensure-view! "view-1")
  (swap! view-state/!views assoc-in ["view-1" :counts :server]
    {:generation 3
     :basis-t    41
     :job-id     "job-1"
     :job        {:cancelled? (atom false)
                  :future     nil}
     :snapshot   {:count 120 :status "done" :time "4.05ms"}})
  (let [launches (atom [])]
    (with-redefs [view-state/launch-count-job!
                  (fn [view-id resource-type basis-t]
                    (swap! launches conj [view-id resource-type basis-t])
                    :launched)]
      (view-state/ensure-count-jobs! "view-1" [:server] 99))
    (is (= [["view-1" :server 99]] @launches))
    (let [entry (get-in @view-state/!views ["view-1" :counts :server])]
      (is (= 4 (:generation entry)))
      (is (= 99 (:basis-t entry)))
      (is (= {:count nil :status "pending" :time nil}
             (:snapshot entry))))))

(deftest ensure-count-jobs-keeps-done-counts-when-basis-is-current
  (view-state/ensure-view! "view-1")
  (swap! view-state/!views assoc-in ["view-1" :counts :server]
    {:generation 3
     :basis-t    99
     :job-id     "job-1"
     :job        nil
     :snapshot   {:count 120 :status "done" :time "4.05ms"}})
  (let [launches (atom [])]
    (with-redefs [view-state/launch-count-job!
                  (fn [& args]
                    (swap! launches conj args)
                    :launched)]
      (view-state/ensure-count-jobs! "view-1" [:server] 99))
    (is (empty? @launches))
    (is (= {:generation 3
            :basis-t    99
            :job-id     "job-1"
            :job        nil
            :snapshot   {:count 120 :status "done" :time "4.05ms"}}
           (get-in @view-state/!views ["view-1" :counts :server])))))

(deftest touch-view-reaps-stale-views
  (swap! view-state/!views assoc
    "stale-view" {:subject-id "user-1"
                  :permission :view
                  :heartbeat-ms 0
                  :stream nil
                  :counts (into {}
                            (map (fn [resource-type]
                                   [resource-type {:generation 0
                                                   :job-id nil
                                                   :job nil
                                                   :snapshot {:count nil :status "pending" :time nil}}]))
                            explorer/resource-types)})
  (view-state/touch-view! "fresh-view")
  (is (contains? @view-state/!views "fresh-view"))
  (is (not (contains? @view-state/!views "stale-view"))))
