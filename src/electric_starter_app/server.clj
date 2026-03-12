(ns electric-starter-app.server
  (:require [ring.adapter.jetty :as jetty]
            [ring.middleware.params :refer [wrap-params]]
            [ring.middleware.resource :refer [wrap-resource]]
            [ring.middleware.content-type :refer [wrap-content-type]]
            [clojure.tools.logging :as log]
            [mount.core :as mount]
            [electric-starter-app.data.config :as data.config]
            [electric-starter-app.data.seed :as seed]
            [electric-starter-app.eacl :as authz]
            [electric-starter-app.routes :as routes]
            [datomic.api :as d]))

(defn seeded? [conn]
  (try
    (pos? (or (d/q '[:find (count ?s) . :where [?s :server/name]] (d/db conn)) 0))
    (catch Exception _ false)))

(defn -main [& args]
  (log/info "Starting Mount components...")
  (mount/start #'data.config/conn #'authz/acl)

  (if (seeded? data.config/conn)
    (log/info "Database already seeded, skipping.")
    (do (log/info "Seeding database...")
        (seed/install-schema+fixtures! data.config/conn)))

  (log/info "Starting Jetty server...")
  (let [handler (-> routes/handler
                    (wrap-resource "public/electric_starter_app")
                    (wrap-content-type)
                    (wrap-params))
        server  (jetty/run-jetty handler
                  {:host "localhost" :port 8089 :join? false})]
    (log/info "Server running at http://localhost:8089")
    server))
