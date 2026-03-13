(ns electric-starter-app.server
  (:require [clojure.tools.logging :as log]
            [electric-starter-app.data.config :as data.config]
            [electric-starter-app.data.seed :as seed]
            [electric-starter-app.eacl :as authz]
            [electric-starter-app.view-state :as view-state]
            [electric-starter-app.routes :as routes]
            [mount.core :as mount]
            [ring.adapter.jetty :as jetty]
            [ring.middleware.content-type :refer [wrap-content-type]]
            [ring.middleware.params :refer [wrap-params]]
            [ring.middleware.resource :refer [wrap-resource]]))

(def default-port 8089)
(defonce !seed-task (atom nil))
(defonce !seed-status (atom {:status :idle}))

(defn seed-runtime!
  [conn {:keys [seed/profile]}]
  (let [profile' (or profile seed/default-seed-profile)]
    (seed/install-schema+fixtures! conn {:seed/profile profile'})))

(defn stop-seeding!
  []
  (when-let [task @!seed-task]
    (future-cancel task))
  (reset! !seed-task nil)
  (reset! !seed-status {:status :idle}))

(defn start-seeding!
  [conn {:keys [seed/profile] :as opts}]
  (let [profile' (or profile seed/default-seed-profile)]
    (stop-seeding!)
    (reset! !seed-status {:status :seeding
                          :profile profile'})
    (reset! !seed-task
      (future
        (try
          (let [result (seed-runtime! conn opts)]
            (reset! !seed-status
              (merge result
                {:status  :ready
                 :profile profile'})))
          (catch Throwable t
            (log/error t "Background seed failed" {:profile profile'})
            (reset! !seed-status
              {:status  :error
               :profile profile'
               :error   (or (ex-message t) "Seed failed.")}))
          (finally
            (reset! !seed-task nil)))))))

(defn app-handler
  []
  (-> routes/handler
      (wrap-resource "public/electric_starter_app")
      (wrap-content-type)
      (wrap-params)))

(defn -main
  [& [{:keys [port seed/profile] :or {port default-port}}]]
  (log/info "Starting mount components")
  (mount/start #'data.config/conn #'authz/acl)
  (view-state/reset-views!)
  (start-seeding! data.config/conn {:seed/profile profile})
  (log/info "Starting Jetty on port" port)
  (let [server (jetty/run-jetty (app-handler)
                 {:host  "localhost"
                  :port  port
                  :join? false})]
    (log/info "Server running at" (str "http://localhost:" port))
    server))
