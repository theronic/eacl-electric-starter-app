(ns electric-starter-app.support
  (:require [datomic.api :as d]
            [eacl.datomic.core :as eacl.datomic]
            [electric-starter-app.data.seed :as seed]))

(defn make-acl
  [conn]
  (eacl.datomic/make-client conn
    {:entity->object-id (fn [entity] (:eacl/id entity))
     :object-id->ident  (fn [object-id] [:eacl/id object-id])}))

(defn with-test-conn*
  [profile f]
  (let [uri (str "datomic:mem://eacl-datastar-test-" (random-uuid))]
    (d/create-database uri)
    (let [conn (d/connect uri)]
      (try
        (seed/install-schema+fixtures! conn {:seed/profile profile})
        (f conn (make-acl conn))
        (finally
          (.release conn)
          (d/delete-database uri))))))
