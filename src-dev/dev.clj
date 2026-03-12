(ns dev
  (:require [electric-starter-app.server :as server]))

(defonce !server (atom nil))

(comment (-main))

(defn -main [& args]
  (reset! !server (server/-main)))

(defn stop! []
  (when-let [s @!server]
    (.stop s)
    (reset! !server nil)))
