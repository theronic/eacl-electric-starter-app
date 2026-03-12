(ns electric-starter-app.data.config
  (:require
    [datomic.api :as d]
    [mount.core :as mount :refer [defstate]]))

(def datomic-uri "datomic:mem://electric-eacl")

(comment
  (d/delete-database datomic-uri)
  (mount/stop #'conn)
  (mount/start #'conn))

(defstate conn
  :start (do
           (d/create-database datomic-uri)
           (d/connect datomic-uri))
  :stop (when conn
          (.release conn)))

(comment
  datomic-uri
  (d/q '[:find (count ?server) .
         :where
         [?server :server/name]]
    (d/db conn)))
