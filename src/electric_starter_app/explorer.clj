(ns electric-starter-app.explorer
  (:require [clojure.tools.logging :as log]
            [datomic.api :as d]
            [eacl.core :as eacl]
            [eacl.datomic.schema :as schema]
            [electric-starter-app.eacl :as authz]))

(def resource-types [:account :team :vpc :server])
(def resource-type-order (zipmap resource-types (range)))
(def quick-subjects
  [{:id "super-user" :label "Super User"}
   {:id "user-1" :label "User 1"}
   {:id "user-2" :label "User 2"}])

(def resource-page-size 20)
(def user-page-size 20)
(def max-expansion-depth 4)

(def group-signal-map
  {:account {:expanded     :accountExpanded
             :cursor-stack :accountPrev
             :count        :countAccount
             :count-time   :countAccountTime
             :count-status :countAccountStatus
             :count-version :countAccountVersion
             :count-applied-version :countAccountAppliedVersion}
   :team    {:expanded     :teamExpanded
             :cursor-stack :teamPrev
             :count        :countTeam
             :count-time   :countTeamTime
             :count-status :countTeamStatus
             :count-version :countTeamVersion
             :count-applied-version :countTeamAppliedVersion}
   :vpc     {:expanded     :vpcExpanded
             :cursor-stack :vpcPrev
             :count        :countVpc
             :count-time   :countVpcTime
             :count-status :countVpcStatus
             :count-version :countVpcVersion
             :count-applied-version :countVpcAppliedVersion}
   :server  {:expanded     :serverExpanded
             :cursor-stack :serverPrev
             :count        :countServer
             :count-time   :countServerTime
             :count-status :countServerStatus
             :count-version :countServerVersion
             :count-applied-version :countServerAppliedVersion}})

(defonce !basis-cache
  (atom {:permissions-by-type    nil
         :schema-graph           nil
         :relations-by-parent    nil}))

(defonce !cache-stats
  (atom {:permissions-by-type 0
         :schema-graph        0
         :relations-by-parent 0}))

(defn reset-caches!
  []
  (reset! !basis-cache {:permissions-by-type nil
                        :schema-graph        nil
                        :relations-by-parent nil})
  (reset! !cache-stats {:permissions-by-type 0
                        :schema-graph        0
                        :relations-by-parent 0}))

(defn- cached-by-basis!
  [cache-key db builder]
  (let [basis (d/basis-t db)
        entry (get @!basis-cache cache-key)]
    (if (= basis (:basis-t entry))
      (:value entry)
      (let [value (builder)]
        (swap! !basis-cache assoc cache-key {:basis-t basis :value value})
        (swap! !cache-stats update cache-key (fnil inc 0))
        value))))

(defn- safe-keyword
  [x]
  (cond
    (keyword? x) x
    (string? x)  (keyword x)
    :else        nil))

(defn current-subject-id
  [signals]
  (or (:subjectId signals) "user-1"))

(defn current-permission
  [signals]
  (or (safe-keyword (:permission signals)) :view))

(defn selected-resource
  [signals]
  (when-let [resource-id (:selectedResourceId signals)]
    (when-let [resource-type (safe-keyword (:selectedResourceType signals))]
      {:type resource-type
       :id   resource-id})))

(defn signal-value
  [signals signal-key]
  (get signals signal-key))

(defn- signal-map-value
  [value-map signal-key]
  (or (get value-map signal-key)
      (when (string? signal-key)
        (get value-map (keyword signal-key)))
      (when (keyword? signal-key)
        (get value-map (name signal-key)))))

(defn group-expanded?
  [signals resource-type]
  (boolean (signal-value signals (get-in group-signal-map [resource-type :expanded]))))

(defn group-cursors
  [signals resource-type]
  (vec (or (signal-value signals (get-in group-signal-map [resource-type :cursor-stack])) [])))

(defn group-page-number
  [signals resource-type]
  (inc (count (group-cursors signals resource-type))))

(defn current-group-cursor
  [signals resource-type]
  (peek (group-cursors signals resource-type)))

(defn count-value
  [signals resource-type]
  (signal-value signals (get-in group-signal-map [resource-type :count])))

(defn count-status
  [signals resource-type]
  (signal-value signals (get-in group-signal-map [resource-type :count-status])))

(defn count-time
  [signals resource-type]
  (signal-value signals (get-in group-signal-map [resource-type :count-time])))

(defn resource-key
  [{:keys [type id]}]
  (str (name type) "|" id))

(defn expanded-key-set
  [signals]
  (into #{} (or (:expandedKeys signals) [])))

(defn expanded-section-key-set
  [signals]
  (into #{} (or (:expandedSectionKeys signals) [])))

(defn resource-expanded?
  [signals resource]
  (contains? (expanded-key-set signals) (resource-key resource)))

(defn child-group-key
  [parent resource-type]
  (str (resource-key parent) ">" (name resource-type)))

(defn section-expanded?
  [signals section-key]
  (contains? (expanded-section-key-set signals) section-key))

(defn child-group-cursors
  [signals section-key]
  (vec (or (signal-map-value (:nestedPrev signals) section-key) [])))

(defn child-group-page-number
  [signals section-key]
  (inc (count (child-group-cursors signals section-key))))

(defn current-child-group-cursor
  [signals section-key]
  (peek (child-group-cursors signals section-key)))

(defn- user-sort-key
  [user-id]
  [(case user-id
     "super-user" 0
     "user-1" 1
     "user-2" 2
     99)
   user-id])

(defn- permission-sort-key
  [permission]
  [(case permission
     :view 0
     :admin 1
     50)
   (name permission)])

(defn- resource-sort-key
  [resource]
  [(get resource-type-order (:type resource) 99)
   (or (:display-name resource) (:id resource))])

(defn- hydrate-objects
  [db objects]
  (let [ids      (mapv :id objects)
        pulls    (if (seq ids)
                   (d/pull-many db
                     [:eacl/id :account/name :team/name :vpc/name :server/name]
                     (mapv (fn [id] [:eacl/id id]) ids))
                   [])
        entity-by-id
                 (into {}
                   (keep (fn [entity]
                           (when-let [entity-id (:eacl/id entity)]
                             [entity-id entity])))
                   pulls)]
    (mapv (fn [{:keys [id] :as object}]
            (let [entity (get entity-by-id id)]
              (assoc (merge entity object)
                :display-name
                (or (:account/name entity)
                    (:team/name entity)
                    (:vpc/name entity)
                    (:server/name entity)
                    id))))
      objects)))

(defn hydrate-resource
  [db resource]
  (first (hydrate-objects db [resource])))

(defn- known-user-id-stream
  [acl]
  (->> (eacl/read-relationships acl {:subject/type :user})
       (keep (comp :id :subject))
       (remove nil?)
       distinct
       (sort-by user-sort-key)))

(defn paged-known-users
  [db acl signals]
  (let [requested-page        (max 0 (long (or (:userPage signals) 0)))
        started-at            (System/nanoTime)
        all-users             (vec (known-user-id-stream acl))
        total                 (count all-users)
        max-page              (max 0 (long (quot (max 0 (dec total)) user-page-size)))
        effective-page        (min requested-page max-page)
        offset                (* effective-page user-page-size)
        end                   (min total (+ offset user-page-size))
        page-users            (subvec all-users offset end)
        elapsed               (- (System/nanoTime) started-at)]
    {:items      page-users
     :page       effective-page
     :total      total
     :time       elapsed
     :has-prev?  (pos? effective-page)
     :has-next?  (< end total)
     :page-start (if (seq page-users) (inc offset) 0)
     :page-end   end}))

(defn- build-permissions-by-type
  [db]
  (let [{:keys [permissions]} (schema/read-schema db)]
    (->> permissions
         (group-by :eacl.permission/resource-type)
         (map (fn [[resource-type perms]]
                [resource-type
                 (->> perms
                      (map :eacl.permission/permission-name)
                      distinct
                      (sort-by permission-sort-key)
                      vec)]))
         (into {}))))

(defn permissions-by-type
  [db]
  (cached-by-basis! :permissions-by-type db #(build-permissions-by-type db)))

(defn available-permissions
  [db]
  (->> (permissions-by-type db)
       vals
       (apply concat)
       distinct
       (sort-by permission-sort-key)
       vec))

(defn permissions-for-resource
  [db resource-type]
  (vec (get (permissions-by-type db) resource-type [])))

(defn- build-relations-by-parent
  [db]
  (->> (d/q '[:find [(pull ?relation [:db/id
                                      :eacl.relation/resource-type
                                      :eacl.relation/relation-name
                                      :eacl.relation/subject-type]) ...]
              :where
              [?relation :eacl.relation/relation-name ?relation-name]]
         db)
       (group-by :eacl.relation/subject-type)
       (map (fn [[subject-type relations]]
              [subject-type
               (->> relations
                    (group-by :eacl.relation/resource-type)
                    (map (fn [[resource-type defs]]
                           [resource-type
                            (vec (sort-by (juxt :eacl.relation/relation-name :db/id) defs))]))
                    (into {}))]))
       (into {})))

(defn relations-by-parent
  [db]
  (cached-by-basis! :relations-by-parent db #(build-relations-by-parent db)))

(defn child-resource-types
  [db parent-type]
  (->> (get (relations-by-parent db) parent-type)
       keys
       (sort-by #(get resource-type-order % 99))
       vec))

(defn child-relation-defs
  [db parent-type resource-type]
  (vec (get-in (relations-by-parent db) [parent-type resource-type] [])))

(declare try-count-resources)

(defn total-server-count
  [acl]
  (:count (try-count-resources acl
            {:subject       (authz/->user "super-user")
             :permission    :view
             :resource/type :server
             :limit         Long/MAX_VALUE})))

(defn schema-source
  [db]
  (or (d/q '[:find ?schema-string .
             :where
             [?schema :eacl/id "schema-string"]
             [?schema :eacl/schema-string ?schema-string]]
        db)
      ""))

(defn- permission-node-id
  [resource-type permission-name]
  (str (name resource-type) ":" (name permission-name)))

(defn- build-schema-graph
  [db]
  (let [{:keys [relations permissions]} (schema/read-schema db)
        relation-targets (into {}
                          (map (fn [relation]
                                 [[(:eacl.relation/resource-type relation)
                                   (:eacl.relation/relation-name relation)]
                                  (:eacl.relation/subject-type relation)]))
                          relations)
        resource-types   (->> (concat
                               (mapcat (juxt :eacl.relation/resource-type :eacl.relation/subject-type) relations)
                               (map :eacl.permission/resource-type permissions))
                              distinct
                              (sort-by name))
        permission-nodes (->> permissions
                              (map (juxt :eacl.permission/resource-type :eacl.permission/permission-name))
                              distinct
                              (sort-by (fn [[resource-type permission-name]]
                                         [(name resource-type) (permission-sort-key permission-name)]))
                              (mapv (fn [[resource-type permission-name]]
                                      {:id            (permission-node-id resource-type permission-name)
                                       :label         (name permission-name)
                                       :kind          "permission"
                                       :resource-type (name resource-type)
                                       :type          (name resource-type)})))
        resource-nodes   (mapv (fn [resource-type]
                                 {:id    (name resource-type)
                                  :label (name resource-type)
                                  :kind  "resource"
                                  :type  (name resource-type)})
                           resource-types)
        relation-links   (->> relations
                              (sort-by (juxt :eacl.relation/resource-type
                                             :eacl.relation/relation-name
                                             :eacl.relation/subject-type))
                              (mapv (fn [relation]
                                      {:source (name (:eacl.relation/resource-type relation))
                                       :target (name (:eacl.relation/subject-type relation))
                                       :label  (name (:eacl.relation/relation-name relation))
                                       :kind   "relation"})))
        definition-links (->> permissions
                              (map (juxt :eacl.permission/resource-type :eacl.permission/permission-name))
                              distinct
                              (sort-by (fn [[resource-type permission-name]]
                                         [(name resource-type) (permission-sort-key permission-name)]))
                              (mapv (fn [[resource-type permission-name]]
                                      {:source (name resource-type)
                                       :target (permission-node-id resource-type permission-name)
                                       :label  "defines"
                                       :kind   "defines"})))
        permission-links (->> permissions
                              (mapv (fn [{:eacl.permission/keys [resource-type
                                                                 permission-name
                                                                 source-relation-name
                                                                 target-type
                                                                 target-name]}]
                                      (let [source-id        (permission-node-id resource-type permission-name)
                                            related-type     (if (= :self source-relation-name)
                                                               resource-type
                                                               (get relation-targets [resource-type source-relation-name]))
                                            relation-target  (if (= :self source-relation-name)
                                                               (get relation-targets [resource-type target-name])
                                                               (get relation-targets [related-type target-name]))
                                            permission-target (permission-node-id (or related-type resource-type) target-name)]
                                        (cond
                                          (and (= target-type :permission) related-type)
                                          {:source source-id
                                           :target permission-target
                                           :label  (name source-relation-name)
                                           :kind   "permission"}

                                          (and (= target-type :relation) relation-target)
                                          {:source source-id
                                           :target (name relation-target)
                                           :label  (if (= :self source-relation-name)
                                                     (name target-name)
                                                     (str (name source-relation-name) "→" (name target-name)))
                                           :kind   "permission"}

                                          :else
                                          nil))))
                              (remove nil?)
                              vec)]
    {:schema-text (schema-source db)
     :nodes       (vec (concat resource-nodes permission-nodes))
     :links       (vec (concat relation-links definition-links permission-links))}))

(defn schema-graph-data
  [db]
  (cached-by-basis! :schema-graph db #(build-schema-graph db)))

(defn schema-panel-data
  [db]
  (schema-graph-data db))

(def object-builders
  {:account  authz/->account
   :platform authz/->platform
   :server   authz/->server
   :team     authz/->team
   :user     authz/->user
   :vpc      authz/->vpc})

(defn object-ref
  [resource-type object-id]
  (when (and resource-type object-id)
    (when-let [builder (get object-builders resource-type)]
      (builder object-id))))

(defn try-lookup-resources
  [db acl query]
  (let [started-at (System/nanoTime)]
    (try
      (let [{:keys [data cursor] :as result} (eacl/lookup-resources acl query)]
        (assoc result
          :items (hydrate-objects db data)
          :time  (- (System/nanoTime) started-at)))
      (catch Exception ex
        (log/error ex "lookup-resources failed" query)
        {:items  []
         :data   []
         :cursor nil
         :error  (ex-message ex)
         :time   (- (System/nanoTime) started-at)}))))

(defn try-count-resources
  [acl query]
  (let [started-at (System/nanoTime)]
    (try
      (let [{:keys [count cursor] :as result} (eacl/count-resources acl query)]
        (assoc result :time (- (System/nanoTime) started-at)))
      (catch Exception ex
        (log/error ex "count-resources failed" query)
        {:count  0
         :cursor nil
         :error  (ex-message ex)
         :time   (- (System/nanoTime) started-at)}))))

(defn top-level-group-data
  [db acl signals resource-type]
  (let [expanded? (group-expanded? signals resource-type)
        count-signal (count-value signals resource-type)]
    (cond-> {:resource-type resource-type
             :expanded?     expanded?
             :count         count-signal
             :count-status  (count-status signals resource-type)
             :page-number   (group-page-number signals resource-type)}
      expanded?
      (merge
        (let [result     (try-lookup-resources db acl
                           {:subject       (authz/->user (current-subject-id signals))
                            :permission    (current-permission signals)
                            :resource/type resource-type
                            :cursor        (current-group-cursor signals resource-type)
                            :limit         resource-page-size})
              item-count (count (:items result))
              start      (if (pos? item-count)
                           (inc (* resource-page-size (dec (group-page-number signals resource-type))))
                           0)]
          {:page-start (if (pos? item-count) start 0)
           :page-end   (+ (max 0 (dec start)) item-count)
           :items      (:items result)
           :next-cursor (:cursor result)
           :error      (:error result)
           :time       (:time result)})))))

(declare build-resource-node)

(defn- dedupe-resources
  [resources]
  (:items
   (reduce (fn [{:keys [seen items]} resource]
             (let [key (resource-key resource)]
               (if (contains? seen key)
                 {:seen seen
                  :items items}
                 {:seen  (conj seen key)
                  :items (conj items resource)})))
     {:seen #{}
      :items []}
     resources)))

(defn- child-group-resources
  [acl parent relation-defs resource-type]
  (->> relation-defs
       (mapcat (fn [{relation-name :eacl.relation/relation-name}]
                 (eacl/read-relationships acl
                   {:subject/type      (:type parent)
                    :subject/id        (:id parent)
                    :resource/type     resource-type
                    :resource/relation relation-name})))
       (map :resource)
       dedupe-resources
       (sort-by resource-sort-key)
       vec))

(defn- authorized-child-group-resources
  [acl signals parent relation-defs resource-type]
  (let [subject    (authz/->user (current-subject-id signals))
        permission (current-permission signals)]
    (->> (child-group-resources acl parent relation-defs resource-type)
         (filter #(eacl/can? acl subject permission %))
         vec)))

(defn- paginate-child-resources
  [resources cursor-token]
  (let [resources'  (vec resources)
        total       (count resources')
        index-by-id (zipmap (map :id resources') (range))
        start-index (if cursor-token
                      (if-let [idx (get index-by-id cursor-token)]
                        (inc idx)
                        total)
                      0)
        end-index   (min total (+ start-index resource-page-size))
        page-items  (subvec resources' start-index end-index)]
    {:items       page-items
     :total       total
     :page-start  (if (seq page-items) (inc start-index) 0)
     :page-end    end-index
     :next-cursor (when (< end-index total)
                    (:id (peek page-items)))}))

(defn- child-group-data
  [db acl signals parent resource-type depth visited]
  (let [section-key   (child-group-key parent resource-type)
        expanded?     (section-expanded? signals section-key)
        relation-defs (child-relation-defs db (:type parent) resource-type)
        page-number   (child-group-page-number signals section-key)]
    (let [started-at (System/nanoTime)]
      (try
        (let [authorized-items (authorized-child-group-resources acl signals parent relation-defs resource-type)
              {:keys [items total page-start page-end next-cursor]}
              (paginate-child-resources authorized-items
                (current-child-group-cursor signals section-key))
              hydrated-items   (hydrate-objects db items)
              rendered-items   (->> hydrated-items
                                    (remove #(contains? visited (resource-key %)))
                                    (mapv #(build-resource-node db acl signals % (inc depth) visited)))]
          (cond-> {:resource-type resource-type
                   :section-key   section-key
                   :parent        parent
                   :parent-depth  depth
                   :expanded?     expanded?
                   :page-number   page-number
                   :total         total
                   :time          (- (System/nanoTime) started-at)}
            expanded?
            (assoc :page-start  page-start
                   :page-end    page-end
                   :items       rendered-items
                   :next-cursor next-cursor)))
        (catch Exception ex
          (log/error ex "child relationship lookup failed"
            {:parent parent
             :resource-type resource-type})
          {:resource-type resource-type
           :section-key   section-key
           :parent        parent
           :parent-depth  depth
           :expanded?     expanded?
           :page-number   page-number
           :total         0
           :page-start    0
           :page-end      0
           :items         []
           :error         (ex-message ex)
           :time          (- (System/nanoTime) started-at)})))))

(defn- read-child-groups
  [db acl signals parent depth visited]
  (try
    {:groups (->> (child-resource-types db (:type parent))
                  (map #(child-group-data db acl signals parent % depth visited))
                  (filter #(pos? (or (:total %) 0)))
                  vec)}
    (catch Exception ex
      (log/error ex "read-child-groups failed" parent)
      {:groups []
       :error  (ex-message ex)})))

(defn build-resource-node
  [db acl signals resource depth visited]
  (let [expanded? (resource-expanded? signals resource)
        visited'  (conj visited (resource-key resource))
        expandable? (boolean (seq (child-resource-types db (:type resource))))
        base      (assoc resource
                    :depth       depth
                    :expanded?   expanded?
                    :expandable? expandable?)]
    (if (and expanded? (< depth max-expansion-depth))
      (assoc base :children (read-child-groups db acl signals resource depth visited'))
      base)))

(defn group-data
  [db acl signals resource-type]
  (let [group (top-level-group-data db acl signals resource-type)]
    (if (and (:expanded? group) (seq (:items group)))
      (update group :items #(mapv (fn [resource]
                                    (build-resource-node db acl signals resource 1 #{}))
                            %))
      group)))

(defn resource-node-data
  [db acl signals resource-type resource-id depth]
  (when-let [resource (hydrate-resource db {:type resource-type :id resource-id})]
    (build-resource-node db acl signals resource depth #{})))

(defn resource-section-data
  [db acl signals parent-type parent-id resource-type depth]
  (when-let [parent (hydrate-resource db {:type parent-type :id parent-id})]
    (child-group-data db acl signals parent resource-type depth #{(resource-key parent)})))

(defn resource-panel-data
  [db acl signals]
  (mapv #(group-data db acl signals %) resource-types))

(defn resource-exists?
  [db {:keys [id]}]
  (boolean (d/entid db [:eacl/id id])))

(defn resource-detail-data
  [db acl signals]
  (if-let [resource (selected-resource signals)]
    (if-not (resource-exists? db resource)
      {:resource resource
       :error    (str "Resource " (:id resource) " could not be resolved.")}
      (let [resource-ref (object-ref (:type resource) (:id resource))
            hydrated     (hydrate-resource db resource)]
        {:resource hydrated
         :permissions
         (mapv (fn [permission]
                 (let [started-at (System/nanoTime)]
                   (try
                     (let [{:keys [data]} (eacl/lookup-subjects acl
                                          {:resource     resource-ref
                                           :permission   permission
                                           :subject/type :user})]
                       {:permission permission
                        :subjects   (->> data
                                         (sort-by :id)
                                         vec)
                        :time       (- (System/nanoTime) started-at)})
                     (catch Exception ex
                       (log/error ex "lookup-subjects failed" resource permission)
                       {:permission permission
                        :subjects   []
                        :error      (ex-message ex)
                        :time       (- (System/nanoTime) started-at)}))))
           (permissions-for-resource db (:type resource)))}))
    {:resource nil}))

(defn human-duration
  [nanos]
  (when nanos
    (let [millis (/ (double nanos) 1000000.0)]
      (format "%.2fms" millis))))
