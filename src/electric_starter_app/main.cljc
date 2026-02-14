(ns electric-starter-app.main
  (:require #?(:clj [eacl.datomic.impl :as impl])
            [hyperfiddle.electric3 :as e]
            [hyperfiddle.electric-dom3 :as dom]
            #?(:clj [eacl.datomic.schema :as schema])
            #?(:clj [datomic.api :as d])
            [missionary.core :as m]
            #?(:clj [electric-starter-app.data.config :as data.config :refer [conn]])
            #?(:clj [electric-starter-app.data.globals :as g])
            #?(:clj [eacl.datomic.impl.indexed])            ; just for new count-subjects.
            #?(:clj [electric-starter-app.eacl :as authz :refer [acl ->user ->account ->server]])
            #?(:clj [clojure.tools.logging :as log])
            #?(:clj [electric-starter-app.data.count :as counting])
            #?(:clj [eacl.core :as eacl])))

(comment
  (def db (d/db conn))
  (seq (d/datoms db
         :aevt :eacl.v7.relationship/subject-type+relation+resource-type+resource
         [:user])))

#?(:clj (defn now [] (. System (nanoTime))))

#?(:clj (defn format-elapsed [delta]
          (if delta
            (str (/ (double delta) 1000000.0) " ms")
            nil)))

#?(:clj (defn try-lookup-resources [acl qry]
          (log/debug 'try-lookup-resources qry)
          (let [start-time (now)]
            (try
              (let [{:as   result
                     :keys [data cursor]} (eacl/lookup-resources acl qry)]
                (log/debug 'try-lookup-resources 'results (count data))
                (assoc result
                  :time (- (now) start-time)))
              ; temp. exception.
              (catch Exception ex
                (log/error 'try-lookup-resources-ex ex)
                {:data   []
                 :error  (ex-message ex)
                 :cursor nil
                 :time   (- (now) start-time)})))))

(comment
  (eacl/lookup-resources acl
    {:subject (->user "6901ced7-ec25-4983-ab53-a6f2974ddc4c")
     :permission :view
     :resource/type :server
     :cursor nil
     :limit 50})

  (require '[eacl.datomic.impl.indexed :as impl])

  (seq (d/datoms (d/db conn) :avet :eacl.v7.relationship/subject-type+relation+resource-type+resource))

  (seq (d/datoms (d/db conn) :avet :eacl.v7.relationship/resource-type+relation+subject-type+subject))

  (seq (d/seek-datoms (d/db conn) :avet :eacl.v7.relationship/resource-type+relation+subject-type+subject))

  (d/touch (d/entity (d/db conn) 17592186045420))

  (take 10 (d/q '[:find (pull ?server [*])
                  :where
                  [?server :server/account ?account]]
             (d/db conn)))

  (require '[eacl.datomic.core])
  (require '[eacl.datomic.impl])

  (into [{:db/id          "test"
          :server/account "test"
          :server/name    (str "Servers " "test") ; only to police permission checks.
          :eacl/id        (str "test")}]
    (eacl.datomic.impl/Relationship (d/db conn) (->account "test") :account (->server "test")))

  (impl/lookup-resources (d/db conn)
    {:subject (->user :user/super-user)
     :permission :view
     :resource/type :server
     :cursor nil
     :limit 50})

  ; suspect we are storing wrong values on account

  (eacl/lookup-resources acl
    {:subject (->user "6901ced7-ec25-4983-ab53-a6f2974ddc4c")
     :permission :view
     :resource/type :server
     :cursor nil
     :limit 50}))

(e/defn PaginationButtons [!page-number]
  (e/client
    (dom/div
      (dom/button
        (dom/On "click" (fn [_] (reset! !page-number 1)) nil)
        (dom/text "<< First Page"))

      (dom/button
        (dom/On "click" (fn [_] (swap! !page-number dec)) nil)
        (dom/text "Prev Page"))

      (dom/button
        (dom/On "click" (fn [_] (swap! !page-number inc)) nil)
        (dom/text "Next Page"))

      (dom/button
        (dom/On "click" (fn [_] (reset! !page-number 1)) nil)
        (dom/text "Last Page >>")))))

(e/defn CursorPaginationButtons [!cursors next-cursor]
  (e/client
    (let [cursors (e/watch !cursors)]
      (dom/div
        (dom/button
          (dom/On "click" (fn [_] (reset! !cursors '())) nil)
          (dom/text "<< First Page"))

        (dom/button
          (dom/On "click" (fn [_] (swap! !cursors pop)) nil)
          (dom/props {:disabled (empty? cursors)})
          (dom/text "Prev Page"))

        (dom/button
          (dom/On "click" (fn [_] (swap! !cursors conj next-cursor)) nil)
          (dom/text "Next Page"))

        #_(dom/button
            (dom/On "click" (fn [_] (reset! !page-number 1)) nil)
            (dom/text "Last Page >>"))))))

#?(:clj (defn timed-fn
          "Calls f with args and returns result with metadata {:time millis}."
          [f & args]
          (let [start-time (now)
                result (apply f args)
                end-time (now)]
            (with-meta result {:time (- end-time start-time)}))))

(e/defn AccountServerList [db acl account-id !server]
  (e/client
    (let [selected-server (e/watch !server)

          !cursors        (atom (list))                     ; todo initial value.
          cursors         (e/watch !cursors)
          cursor          (peek cursors)
          limit           50]
      (e/server
        (let [account        (if account-id (authz/->account account-id)) ; if nil, should probably not query.

              {:as         result
               error       :error
               next-cursor :cursor
               time        :time
               paginated   :data} (if account
                                    (e/Offload #(try-lookup-resources acl {:subject       account
                                                                           :permission    :view
                                                                           :resource/type :server
                                                                           :cursor        cursor
                                                                           :limit         limit}))
                                    {:data   []
                                     :error  "missing account-id"
                                     :cursor nil})

              server-ids     (for [result paginated]
                               [:eacl/id (:id result)])
              hydrated       (e/Offload #(d/pull-many db '[:db/id
                                                           :eacl/id
                                                           :server/name]
                                           server-ids))

              diffed-servers (e/diff-by :id hydrated)
              {:as         count-rx
               total-count :count} (if account (e/Offload #(eacl/count-resources acl {:subject       account
                                                                                      :permission    :view
                                                                                      :resource/type :server}))
                                               0)]
          (e/client

            (dom/h1 (dom/text total-count " Account Servers"))

            (dom/div (dom/text "Page Count: " (e/server (count paginated))))
            (dom/div (dom/text "Time: " (e/server (format-elapsed time))))

            (CursorPaginationButtons !cursors next-cursor)

            (dom/ul
              (e/for [server diffed-servers]
                (let [obj-id (:eacl/id server)]
                  (dom/li
                    (dom/props {:style {:background-color (if (= selected-server obj-id) "yellow" "inherit")}})
                    (dom/On "click" (fn [_e] (reset! !server obj-id)) nil)
                    (dom/text "Server: " (e/server (pr-str server)))))))))))))

(e/defn UserAccountList [db acl user-id !account-id]
  (e/client
    (let [selected-account-id (e/watch !account-id)

          !cursors            (atom (list))                 ; todo initial value.
          cursors             (e/watch !cursors)
          cursor              (peek cursors)                ; nil for first page.

          ;!page-number (atom 1)
          ;page-number  (e/watch !page-number)

          ;offset       (* (dec page-number) page-size)
          limit               50]
      (e/server
        (let [user     (if user-id (authz/->user user-id))

              query    {:subject       user
                        :permission    :view
                        :resource/type :account
                        :cursor        cursor
                        :limit         limit}

              _        (case query
                         (prn 'query query))

              {:as         result
               error       :error
               next-cursor :cursor
               paginated   :data
               time        :time} (if-not user
                                    {:data   []
                                     :error  "missing user-id"
                                     :cursor nil}
                                    (e/Offload #(try-lookup-resources acl query)))
              hydrated (d/pull-many db '[:eacl/id]
                         (for [result paginated]
                           [:eacl/id (:id result)]))
              ;[:eacl/id (:id result)]))

              {:as         count-rx
               total-count :count} (if user (e/Offload #(eacl/count-resources acl {:subject       user
                                                                                   :permission    :view
                                                                                   :resource/type :account}))
                                            0)

              {:as          count-rx'
               total-count' :count} (if user (e/Offload #(eacl/count-resources acl {:subject       user
                                                                                    :permission    :view
                                                                                    :cursor        cursor
                                                                                    :resource/type :account}))
                                             0)

              diffed   (e/diff-by :eacl/id hydrated)]
          (e/client
            ;(dom/text "Servers todo fix")
            (dom/h1 (dom/text total-count " User Accounts"))

            (dom/h2 (dom/text total-count' " results after cursor"))

            (CursorPaginationButtons !cursors next-cursor)

            (dom/p (dom/text "Page Count: " (e/server (count paginated))))

            ;(dom/code (dom/text "Result:" (e/server (pr-str result))))

            (when error
              (dom/p (dom/text "Error:" (e/server (pr-str error)))))

            (dom/p (dom/text (e/server (format-elapsed time))))
            (dom/p (dom/text "Cursors: " (e/server (pr-str cursors))))

            ;(PaginationButtons !page-number)

            (dom/ul
              (e/for [account diffed]
                (let [account-id (:eacl/id account)]
                  (dom/li
                    (dom/props {:style {:background-color (if (= selected-account-id account-id) "yellow" "inherit")}})
                    (dom/On "click" (fn [_e] (reset! !account-id account-id)) nil)
                    (dom/text "Account: " (e/server (pr-str account)))))))))))))

(comment
  ()
  (try-lookup-resources acl {:subject       (->user 17592186490487) ; user            ; todo Offload.
                             :permission    :view
                             :resource/type :account
                             :cursor        nil             ; cursor
                             :limit         50}))           ; limit}))

(e/defn UserServerList [db acl user-id !server]
  (e/client
    (let [current-server (e/watch !server)

          !cursors       (atom (list))                      ; todo initial value.
          cursors        (e/watch !cursors)
          cursor         (peek cursors)

          ;!page-number (atom 1)
          ;page-number  (e/watch !page-number)

          ;offset       (* (dec page-number) page-size)
          limit          50]
      (e/server
        (let [user           (if user-id (authz/->user user-id))
              user-eid       (:db/id (d/entity db [:eacl/id user-id])) ; temp until core count is fixed.

              {:as         result
               error       :error
               next-cursor :cursor
               paginated   :data} (if user
                                    (e/Offload #((fn [_db acl]
                                                   (timed-fn try-lookup-resources acl {:subject       user
                                                                                       :permission    :view
                                                                                       :resource/type :server
                                                                                       :cursor        cursor
                                                                                       :limit         limit}))
                                                 ; pass db so it reruns when DB changes
                                                 db acl))
                                    {:data   []
                                     :error  "missing user-id"
                                     :cursor nil})
              time           (:time (meta result))
              hydrated       (d/pull-many db '[:db/id       ; offload this?
                                               :eacl/id
                                               :server/name]
                               (for [result paginated]
                                 [:eacl/id (:id result)]))



              ; this had timed-fn btw.
              total-count (if user (->>
                                     (counting/pages db {:subject       (->user user-eid)
                                                         :permission    :view
                                                         :resource/type :server
                                                         :limit         1000})
                                     (m/reductions + 0)
                                     ;(m/eduction) ; do we need this?
                                     (m/relieve {})
                                     (e/input)))
                                            ;       #(eacl/count-resources acl {:subject       user
                                            ;                                   :permission    :view
                                            ;                                   :resource/type :server})
                                            ;0)

              diffed-servers (e/diff-by :eacl/id hydrated)]
          (e/client
            ;(dom/text "Servers todo fix")
            (dom/h1 (dom/text total-count " User Servers"))
              ;(dom/small (dom/text " (" (e/server (format-elapsed (:time (meta rx-count)))) ")")))
            (dom/text (e/server (format-elapsed time)))

            (dom/div (dom/text "Cursor: " (pr-str cursor)))

            ;(dom/text "Cursors:" (pr-str cursors))
            (CursorPaginationButtons !cursors next-cursor)
            ;(PaginationButtons !page-number)

            (dom/ul
              (e/for [server diffed-servers]
                (let [obj-id (:eacl/id server)]
                  (dom/li
                    (dom/props {:style {:background-color (if (= current-server obj-id) "yellow" "inherit")}})
                    (dom/On "click" (fn [_e] (reset! !server obj-id)) nil)
                    (dom/text "Server: " (e/server (pr-str server)))))))))))))

(comment

  (d/q '[:find (count ?server)                              ;pull ?server [*])
         :in $ ?user
         :where
         [?rel :eacl.relationship/subject ?user]
         [?rel :eacl.relationship/subject-type :user]
         [?rel :eacl.relationship/relation-name :owner]
         [?rel :eacl.relationship/resource-type :account]
         [?rel :eacl.relationship/resource ?account]

         [?rel1 :eacl.relationship/subject ?account]
         [?rel1 :eacl.relationship/subject-type :account]
         [?rel1 :eacl.relationship/relation-name :account]
         [?rel1 :eacl.relationship/resource-type :server]
         [?rel1 :eacl.relationship/resource ?server]

         [?server :server/name]]
    (d/db conn)
    [:eacl/id "68c93efe-0f27-4f55-9225-efc551debab7"])

  (try-lookup-resources acl {:subject       (->user [:eacl/id "user-1"])
                             :permission    :view
                             :resource/type :server
                             :cursor        {:path-index  0
                                             :resource-id 17592186045463}
                             ;{:type :user
                             ; :id 17592186045463}} ;cursor
                             :limit         5}))            ;limit}))

;#?(:clj
;   (defn qry-user-ids [db]
;     (d/q '[:find [?obj-id ...]
;            :where
;            [?user :eacl/type :user]
;            [?user :eacl/id ?obj-id]]
;          db)))

#?(:clj (defn spice-object->entity [db {:as obj :keys [type id]}]
          (if-let [eid (d/entid db id)]                     ; we get back DB ID now. [:eacl/id id])]
            (d/entity db eid)
            (do
              (log/warn "Missing :eacl/id" id)
              nil))))

(comment
  (spice-object->entity (d/db conn) {:id 123}))

#?(:clj
   (defn find-relation-eid
     "this is here to handle v6 -> v7 changes."
     [db resource-type relation-name subject-type]
     (d/q '[:find ?relation
            :in $ ?resource-type ?relation-name ?subject-type
            :where
            [?rel :eacl.relation/resource-type ?resource-type]
            [?rel :eacl.relation/relation-name ?relation-name]
            [?rel :eacl.relation/subject-type ?subject-type]]
       db resource-type relation-name subject-type)))

#?(:clj
   (defn v6-lookup-users-with-accounts [db acl]
     ; note: this enumerates everything.
     (try
       ; some EACL internals here which I don't like:
       (->> (eacl/read-relationships acl {:subject/type      :user
                                          ;:resource/relation :owner
                                          :resource/type     :account})
         (map (comp :id :subject))
         (map (fn [obj-id] [:eacl/id obj-id]))
         (d/pull-many db '[*])))))

;#?(:clj
;   (defn v7-lookup-users-with-accounts [db acl]
;     ; note: this enumerates everything.
;     (try
;       ; some EACL internals here which I don't like:
;       (let [relation-eid (d/q
;                            '[:find ?relation
;                              :in $ ?resource-type
;                              :where
;                              [?rel :eacl.relation/resource-type ?resource-type]
;                              [?rel :eacl.relation/relation-name ?relation-name]
;                              [?rel :eacl.relation/subject-type ?subject-type]]
;                            db :account :owner :user)]
;         (->> (d/index-range db :eacl.v7.relationship/relation+resource
;                [relation-eid]
;                nil)
;           (take-while (fn [{v :v}]
;                         (= relation-eid (first v))))
;           ; todo try take-while
;           (map :e)
;           (d/pull-many db '[:eacl/id])))
;       ;(d/q '[:find [(pull ?subject [*]) ...]               ; temp hack
;       ;       :in $ ?subject-type                           ;?subject-type
;       ;       :where
;       ;       [?subject :eacl.v7.relationship/subject-type+relation+resource-type+resource ?subject-tuple]
;       ;       [(tuple ?subject-type _?relation _?resource-type _?resource) ?subject-tuple]]
;       ;  db :user)
;       ;(->> (eacl/read-relationships acl {:subject/type  :user
;       ;                                   :resource/type :account})
;       ;  (map (comp :id :subject))
;       ;  (map (fn [obj-id] [:eacl/id obj-id]))
;       ;  (d/pull-many db '[*]))
;       ;(map (partial spice-object->entity db))
;       ;(remove nil?)                                   ; should not need this
;       ;(map d/touch))
;       (catch Exception ex
;         (log/error "Exception " ex)
;         []))))

(comment
  (eacl/read-relationships acl {:subject/type      :user
                                ;:resource/relation :owner
                                :resource/type     :account})

  (v6-lookup-users-with-accounts (d/db conn) acl)
  (d/entid (d/db conn) [:eacl/id "user-1"])
  (count (take 30 (v6-lookup-users-with-accounts (d/db conn) acl))))

#?(:clj
   (defn lookup-users-for-account [db acl account]
     (try
       (->> (eacl/lookup-subjects acl {:resource     account
                                       :permission   :view
                                       :subject/type :user})
         (:data)
         (remove nil?)
         (map (partial spice-object->entity db))
         (remove nil?)                                      ; why is this an issue?
         (map d/touch))
       (catch Exception ex
         (log/error 'lookup-users-for-account-ex ex)
         []))))

#?(:clj
   (defn lookup-accounts-for-user [db acl user]
     (->> (eacl/lookup-resources acl {:subject       user
                                      :permission    :view
                                      :resource/type :account})
       (:data)
       (remove nil?)                                        ; should never happen
       (map (partial spice-object->entity db))
       (remove nil?)
       (map d/touch))))

#?(:clj
   (defn qry-accounts [db]
     (d/q '[:find [(pull ?account [*]) ...]
            :where
            [?server :server/account ?account]]
       ;[?account :eacl/type :account]
       ;[?account :eacl/id]]
       db)))

(e/defn PaginatedList [{:keys [total page-size limit offset]} coll diff-fn RenderItem]
  (e/client
    (let [!page-number (atom 1)
          page-number  (max 0 (dec (e/watch !page-number)))
          offset       (* page-number page-size)
          paginated    (->> coll (drop offset) (take limit))
          diffed       (e/diff-by diff-fn paginated)]
      (dom/ul
        (e/server
          (e/for [item diffed]
            (let [obj-id (:eacl/id item)]
              (e/client
                (dom/li
                  ;(dom/On "click" (fn [_e] (on-change-account obj-id)) nil)
                  ; todo link?
                  (dom/text "Object " (e/server (pr-str obj-id))))))))))))

(e/defn AllAccountList [db acl on-change-account]
  (e/client
    (let [!page-number (atom 1)
          page-number  (e/watch !page-number)

          page-size    50

          offset       (* page-size (dec page-number))
          limit        page-size]
      (e/server
        (let [accounts        (e/Offload #(qry-accounts db))
              sorted          (sort-by :db/id accounts)     ; (reverse (sort-by :db/id accounts)) ; temp reverse.
              paginated       (->> sorted (drop offset) (take limit))
              diffed-accounts (e/diff-by :db/id paginated)]
          (e/client
            (dom/h2 (dom/text (e/server (count accounts)) " Accounts:"))
            (dom/ul
              (PaginationButtons !page-number)
              ;(e/server (do (debug-data diffed-accounts)))
              ; if you change this to e/server, Electric crashes on 3rd page
              (e/for [account diffed-accounts]
                (let [obj-id (:eacl/id account)]
                  (e/client
                    (dom/li
                      (dom/On "click" (fn [_e] (on-change-account obj-id)) nil)
                      (dom/text "Account " (e/server (pr-str account))))))))))))))

;(e/defn AccountList [db acl user-id on-change-account]
;  (e/server
;    (let [user            (authz/->user user-id)
;          accounts        (e/Offload #(lookup-accounts-for-user db acl user)) ; (qry-user-ids db) ; or use lookup-users-with-accounts
;          diffed-accounts (e/diff-by :db/id accounts)]
;      (e/client
;        (dom/h2 (dom/text (e/server (count accounts)) " User Accounts:"))
;        (dom/ul
;          (e/server
;            (e/for [account diffed-accounts]
;              (let [obj-id (:eacl/id account)]
;                (e/client
;                  (dom/li
;                    (dom/On "click" (fn [_e] (on-change-account obj-id)) nil)
;                    ; todo link?
;                    (dom/text "Account " (e/server (pr-str account)))))))))))))

(comment
  (let [limit     50
        offset    150
        db        (d/db conn)
        users     (v6-lookup-users-with-accounts db acl)       ; (qry-user-ids db) ; or use lookup-users-with-accounts
        sorted    (->> users (sort-by :db/id))
        paginated (->> sorted (drop offset) (take limit))]
    ;diffed-page (e/diff-by :db/id paginated)]
    (count paginated)))                                     ;(e/as-vec diffed-page))))

(e/defn UserList [db acl !user]
  (e/client
    (let [selected-user (e/watch !user)

          !page-number  (atom 1)
          page-number   (e/watch !page-number)
          page-size     50]
      (e/server
        (let [offset      (* page-size (dec page-number))
              limit       page-size

              users       (e/Offload #(v6-lookup-users-with-accounts db acl))
              sorted      (->> users (sort-by :db/id))
              paginated   (->> sorted (drop offset) (take limit))
              diffed-page (e/diff-by :db/id paginated)]     ; should be :db/id

          ;_           (prn 'diffed-page diffed-page)]
          (e/client
            (dom/h2 (dom/text (e/server (count sorted)) " Users"))
            (dom/p (dom/text "Click to change Authenticated User:"))

            (PaginationButtons !page-number)

            (dom/ul
              (e/client
                (e/for [user diffed-page]                   ; if run in e/server, this e/for fails on 3rd page of pagination, regardless of page size.
                  (let [obj-id (:eacl/id user)]
                    (e/client
                      (dom/li
                        (dom/props {:style {:background-color (if (= selected-user obj-id) "yellow" "inherit")}})
                        (dom/On "click" (fn [_e] (reset! !user obj-id)) nil)
                        ; todo link?
                        (dom/text "User " (e/server (pr-str user)))))))))))))))

(e/defn AccountUserList [db acl account-id on-change-user]
  (e/client
    (let [!page-number (atom 1)
          page-number  (e/watch !page-number)
          page-size    50]
      (e/server
        (let [offset      (* page-size (dec page-number))
              limit       page-size

              account-eid (d/entid db [:eacl/id account-id]) ; to check for existence. EACL will throw if missing.
              account     (authz/->account account-id)

              users       (if account-eid (e/Offload #(lookup-users-for-account db acl account)) [])
              total-count (count users)
              sorted      (->> users (sort-by :db/id))
              paginated   (->> sorted (drop offset) (take limit))
              diffed-page (e/diff-by :db/id paginated)
              _           (prn 'diffed-page diffed-page)]
          (e/client
            (dom/h2 (dom/text (e/server (count sorted)) " of " total-count " Account Users"))
            (dom/p (dom/text "Click to change Authenticated User:"))

            ;(dom/button
            ;  (dom/On "click" (fn [_e] (on-change-user "super-user")) nil)
            ;  (dom/text "Select Super User"))

            (PaginationButtons !page-number)

            (dom/ul
              (e/server
                (e/for [user diffed-page]
                  (let [obj-id (:eacl/id user)]
                    (e/client
                      (dom/li
                        (dom/On "click" (fn [_e] (on-change-user obj-id)) nil)
                        ; todo link?
                        (dom/text "User " (e/server (pr-str user)))))))))))))))

(e/defn Authenticated [user-id]
  (e/server
    (e/client
      (dom/div
        (dom/h1 (dom/text "Viewing as " user-id))))))

(comment
  (impl/count-subjects (d/db conn)))

(e/defn LookupSubjects [db acl subject-type permission resource !subject]
  (e/client
    (let [selected-subject (e/watch !subject)]
      (e/server
        (let [lookup-query {:subject/type subject-type
                            :permission   permission
                            :resource     resource}
              resource-ident [:eacl/id (:id resource)] ; temp.
              ;subject-count (e/Offload #(eacl/count-subjects acl lookup-query)) ; todo impl. but dissoc :limit & cursor.
              subjects     (e/Offload #(->> (eacl/lookup-subjects acl lookup-query)
                                         (:data)))
              subject-count -1 #_(->> (eacl.datomic.impl.indexed/count-subjects acl
                                        (assoc-in lookup-query [:resource :id] resource-ident)) ; temp until count-subjects in core.
                                        ;(assoc-in lookup-query :resource (eacl.datomic.core/spice-object ->) [:resource :id] resource-eid))
                                   (:count))
              diffed       (e/diff-by :id subjects)]
          (e/client
            (dom/div
              (dom/text "lookup query:" (e/server (pr-str lookup-query)))
              ;(dom/text (e/server (pr-str subject-type permission resource)))

              (dom/h3 (dom/text subject-count " Subjects who can " (e/server (pr-str permission)) " " (e/server (pr-str resource))))
              (dom/ul
                (e/for [subject diffed]
                  (let [obj-id (:id subject)]
                    (dom/li
                      (dom/props {:style {:background-color (if (= selected-subject obj-id) "yellow" "inherit")}})
                      (dom/On "click" (fn [_] (reset! !subject obj-id)) nil)
                      (dom/text (:type subject) " " (:id subject))))))))))))) ;(e/server (pr-str subject)))))))))))

#?(:clj (defn count-servers [db]
          (d/q '[:find (count ?server) .
                 :where
                 [?server :server/name]]
            db)))

;#?(:clj (defn do-count-thing [db user-eid]
;          (try
;            (let [rx (counting/count-thing db user-eid)]
;              (prn 'rx rx)
;              rx)
;            (catch Exception ex
;              (prn 'ex ex)
;              -1))))

;#?(:clj (defn slow-count-seed []
;
;          (m/sp (m/sleep 500)
;            v)))

(e/defn Main [ring-request]
  (e/server
    (let [db (e/watch g/!db)]
      (e/client
        (let [!signed-in-user-id  (atom "user-1")           ; :eacl/id in Datomic = Spice Object ID
              signed-in-user-id   (e/watch !signed-in-user-id)
              !account-id         (atom nil)
              account-id          (e/watch !account-id)

              !selected-server-id (atom nil)
              selected-server-id  (e/watch !selected-server-id)] ; "user-1")]              ; just a default. doesn't belong on client. just for testing.
          (binding [dom/node js/document.body]              ; DOM nodes will mount under this one
            (dom/div                                        ; mandatory wrapper div to ensure node ordering - https://github.com/hyperfiddle/electric/issues/74

              (dom/h1 (dom/text "EACL: Electric Clojure Demo"))
              (dom/h2 (dom/text "Total Server Count: " (e/server (count-servers db))))

              ;                      ;(m/ap (let [x (m/?> (m/seed [100 200 300]))]
              ;                      ;        (counting/pages db {:subject       (->user user-eid)
              ;                      ;                            :permission    :view
              ;                      ;                            :resource/type :server})
              ;                      ;        (m/? (m/sleep 500 x))))


                ;(e/server (do-count-thing db (:db/id (d/entity db [:eacl/id "user-1"])))))

              (dom/div
                (dom/props {:style {:display               "grid"
                                    :grid-template-columns "1fr 1fr 1fr 1fr 1fr"}})

                (dom/div
                  (dom/p (dom/text "Selected user: " signed-in-user-id))
                  (dom/button
                    (dom/On "click" #(reset! !signed-in-user-id "super-user") nil)
                    (dom/text "Select Super User"))
                  (UserList db acl !signed-in-user-id))

                (dom/div
                  (UserAccountList db acl signed-in-user-id !account-id))

                (dom/div
                  (dom/p (dom/text "Selected Server: " selected-server-id))
                  (when true                                ; false
                    (UserServerList db acl signed-in-user-id !selected-server-id)))

                (dom/div
                  (dom/p (dom/text "Selected Account: " account-id))
                  (when true                                ; false ; true                                ; false
                    (AccountServerList db acl account-id !selected-server-id)))

                (dom/div
                  (dom/text "Selected Server")
                  (when selected-server-id
                    (LookupSubjects db acl :user :view
                      (e/server (authz/->server selected-server-id))
                      !signed-in-user-id)))))))))))

(defn electric-boot [ring-request]
  #?(:clj  (e/boot-server {} Main (e/server ring-request))  ; inject server-only ring-request
     :cljs (e/boot-client {} Main (e/server (e/amb)))))     ; symmetric – same arity – no-value hole in place of server-only ring-request
