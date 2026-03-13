(ns electric-starter-app.data.config
  (:require [clojure.string :as str]
            [datomic.api :as d]
            [mount.core :refer [defstate]]))

(def default-datomic-uri "datomic:mem://electric-eacl-v7")
(def datomic-uri
  (or (System/getenv "DATOMIC_URI") default-datomic-uri))

(comment
  (d/delete-database datomic-uri))

(defn- in-memory-uri?
  [uri]
  (str/starts-with? uri "datomic:mem://"))

(defstate conn
  :start (do
           (when (in-memory-uri? datomic-uri)
             (d/delete-database datomic-uri))
           (d/create-database datomic-uri)
           (d/connect datomic-uri))
  :stop (when conn
          (.release conn)
          (when (in-memory-uri? datomic-uri)
            (d/delete-database datomic-uri))))
