(ns dev
  (:require [electric-starter-app.server :as server]
            [electric-starter-app.view-state :as view-state]
            [mount.core :as mount]))

(defonce !server (atom nil))

(defn stop-backend!
  []
  (server/stop-seeding!)
  (view-state/reset-views!)
  (when-let [running @!server]
    (.stop running)
    (reset! !server nil))
  (mount/stop))

(defn restart-backend!
  ([] (restart-backend! {}))
  ([opts]
   (stop-backend!)
   (reset! !server (server/-main opts))))

(defn -main
  [& _args]
  (restart-backend! {}))
