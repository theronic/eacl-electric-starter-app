(ns electric-starter-app.play
  (:require [electric-starter-app.data.globals :as g :refer [!db]]
            [electric-starter-app.eacl :as authz :refer [acl]]
            [eacl.core :as eacl]))

(comment

  (eacl/count-resources acl {:subject       (authz/->user "super-user")
                             :permission    :view
                             :resource/type :server
                             :limit 10
                             :cursor        {:resource (eacl/spice-object :server Long/MAX_VALUE)}})

  (eacl/lookup-resources acl {:consistency   :fully-consistent ;eacl/fully-consistent
                              :subject       (authz/->user "user-1")
                              :permission    :view
                              :resource/type :server})

  (eacl/lookup-resources acl {:subject       (authz/->user "super-user") ;eacl/fully-consistent
                              :permission    :admin
                              :resource/type :server
                              :consistency   :fully-consistent})

  (eacl/lookup-resources acl {:subject       (authz/->user "super-user") ;eacl/fully-consistent
                              :permission    :admin
                              :resource/type :server
                              :consistency   :fully-consistent})

  (eacl/lookup-resources acl {:consistency   :fully-consistent ;eacl/fully-consistent
                              :subject       (authz/->user "user-1")
                              :permission    :admin
                              :resource/type :server})

  (eacl/lookup-resources client {:consistency   :fully-consistent ;eacl/fully-consistent
                                 :subject/type  :user
                                 :subject/id    "user:petrus"
                                 ;:permission    :admin
                                 :resource/type :server})

  (require '[eacl.datomic.core])
  (def acl (eacl.datomic.core/make-client conn))
  (eacl/lookup-resources acl {:subject       (authz/->user "user:petrus") ;eacl/fully-consistent
                              :permission    :reboot
                              :resource/type :server
                              :consistency   :fully-consistent})

  (eacl/lookup-subjects client {:resource/type :server
                                :permission    :admin})

  acl
  (eacl/can? acl (eacl/spice-object :user "user:petrus") :admin (eacl/spice-object :server "server:1"))

  (require '[eacl.datomic.impl :as spiceomic :refer [Relation Permission Relationship]])

  @(d/transact conn [(Permission :server :owner :admin)])
  @(d/transact conn
               [(Relation :server :owner :user)             ; unique?
                (Permission :server :owner :admin)
                (Relationship [:eacl/id "user:petrus"] :owner [:eacl/id "server:1"])]))

(comment
  (try-lookup-resources acl {:subject       (authz/->user "super-user")
                             :permission    :view
                             :resource/type :server
                             :cursor        nil
                             :limit         50})

  (try-lookup-resources acl {:subject       (authz/->account "super-user")
                             :permission    :view
                             :resource/type :server
                             :cursor        nil
                             :limit         100})

  ; Ok there's a bug here: we don't check the resource type.

  (time (eacl/count-resources acl {:subject       (authz/->account "account-1")
                                   :permission    :view
                                   :resource/type :server})))

(comment (lookup-users-for-account (d/db conn) acl (authz/->account "account-1")))

(comment
  (qry-accounts (d/db conn)))

(comment
  (lookup-users-with-accounts (d/db conn) acl))

(comment
  (d/entid (d/db conn) [:entity/id "account-1"])
  (d/entid (d/db conn) [:entity/id "account-1234"]))

(comment
  (eacl/lookup-subjects acl {:subject/type :user
                             :permission   :view
                             :resource     (authz/->server "server-1")})

  (d/touch (d/entity (d/db conn) [:entity/id "super-user"]))

  (eacl/lookup-subjects acl {:resource     (authz/->server "server-1")
                             :permission   :view
                             :subject/type :user})

  (eacl/lookup-resources acl {:subject       (authz/->user "super-user")
                              :permission    :view
                              :resource/type :server})

  (def *super-user (d/entity (d/db conn) [:entity/id "super-user"]))
  (d/pull (d/db conn) '[*
                        {:eacl.relationship/_subject [*]}
                        {:eacl.relationship/_resource [*]}]
          [:entity/id "super-user"])

  (eacl/read-relationships acl {:subject/type  :user
                                :subject/id    "super-user"
                                :resource/type :platform})

  (eacl/lookup-resources acl {:subject       (authz/->user "super-user")
                              :permission    :platform_admin
                              :resource/type :platform})

  (eacl/lookup-resources acl {:subject       (authz/->user "super-user")
                              :permission    :view
                              :resource/type :server}))