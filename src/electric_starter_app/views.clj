(ns electric-starter-app.views
  (:require [clojure.string :as str]
            [electric-starter-app.explorer :as explorer]
            [hiccup2.core :as h])
  (:import [java.net URLEncoder]))

(defn render-html
  [node]
  (str (h/html node)))

(defn panel-shell
  [title & children]
  (render-html
    [:div.panel-card
     [:div.panel-heading
      [:p.panel-kicker title]]
     children]))

(defn server-stat
  [server-count profile]
  (render-html
    [:div.stat-pill
     [:span.stat-pill__label (name profile)]
     [:strong (format "%,d servers" server-count)]]))

(defn empty-panel
  [title message]
  (panel-shell title [:div.empty-state message]))

(defn- type-class
  [resource-type]
  (str "type-" (name resource-type)))

(defn- js-literal
  [x]
  (pr-str x))

(defn- query-encode
  [x]
  (URLEncoder/encode (str x) "UTF-8"))

(defn- join-js
  [& statements]
  (->> statements
       (mapcat (fn [statement]
                 (if (and (sequential? statement) (not (string? statement)))
                   statement
                   [statement])))
       (remove str/blank?)
       (str/join "; ")))

(defn- refresh-main-js
  []
  "@get('/sse/select-context')")

(defn- dom-token
  [raw]
  (let [slug (-> (str raw)
                 (str/replace #"[^A-Za-z0-9_-]+" "-")
                 (str/replace #"(^-+|-+$)" ""))]
    (str (format "%08x" (bit-and (hash (str raw)) 0xffffffff))
         (when (seq slug)
           (str "-" slug)))))

(defn resource-group-dom-id
  [resource-type]
  (str "resource-group-" (dom-token (name resource-type))))

(defn resource-group-selector
  [resource-type]
  (str "#" (resource-group-dom-id resource-type)))

(defn resource-node-dom-id
  [resource]
  (str "resource-node-" (dom-token (explorer/resource-key resource))))

(defn resource-node-selector
  [resource]
  (str "#" (resource-node-dom-id resource)))

(defn resource-section-dom-id
  [section-key]
  (str "resource-section-" (dom-token section-key)))

(defn resource-section-selector
  [section-key]
  (str "#" (resource-section-dom-id section-key)))

(def resource-panel-summary-dom-id "resource-panel-summary")
(def view-stream-host-dom-id "view-stream-host")

(defn resource-panel-summary-selector
  []
  (str "#" resource-panel-summary-dom-id))

(defn view-stream-host-selector
  []
  (str "#" view-stream-host-dom-id))

(defn view-stream-host
  []
  [:div {:id view-stream-host-dom-id
         :style "display:none"
         :data-init "@get('/sse/view-stream')"
         "data-on:online__window" "@get('/sse/view-stream')"}])

(defn- resource-group-path
  [resource-type]
  (str "/sse/resource-group?type=" (query-encode (name resource-type))))

(defn- resource-node-path
  [{:keys [type id depth]}]
  (str "/sse/resource-node?type=" (query-encode (name type))
       "&id=" (query-encode id)
       "&depth=" (query-encode (or depth 1))))

(defn- resource-section-path
  [{:keys [resource-type parent parent-depth]}]
  (str "/sse/resource-section?parentType=" (query-encode (name (:type parent)))
       "&parentId=" (query-encode (:id parent))
       "&resourceType=" (query-encode (name resource-type))
       "&depth=" (query-encode (or parent-depth 1))))

(defn- signal-name
  [resource-type signal-key]
  (name (get-in explorer/group-signal-map [resource-type signal-key])))

(defn- reset-resource-navigation-js
  []
  (join-js
    "$nestedPrev={}"
    (for [resource-type explorer/resource-types]
      (let [{:keys [cursor-stack count count-time count-status]}
            (get explorer/group-signal-map resource-type)]
        (join-js
          (str "$" (name cursor-stack) "=[]")
          (str "$" (name count) "=null")
          (str "$" (name count-time) "=null")
          (str "$" (name count-status) "=" (js-literal "pending")))))))

(defn select-subject-js
  [subject-id]
  (join-js
    (str "$subjectId=" (js-literal subject-id))
    (str "try{window.sessionStorage.setItem('eacl-explorer-subject-id',"
         (js-literal subject-id)
         ")}catch(_){ }")
    (reset-resource-navigation-js)
    (refresh-main-js)))

(defn select-permission-js
  [permission]
  (join-js
    (str "$permission=" (js-literal (name permission)))
    (str "try{window.sessionStorage.setItem('eacl-explorer-permission',"
         (js-literal (name permission))
         ")}catch(_){ }")
    (reset-resource-navigation-js)
    (refresh-main-js)))

(defn select-resource-js
  [{:keys [type id]}]
  (join-js
    (str "$selectedResourceType=" (js-literal (name type)))
    (str "$selectedResourceId=" (js-literal id))
    "@get('/sse/select-resource')"))

(defn toggle-group-js
  [resource-type]
  (let [expanded-signal (signal-name resource-type :expanded)]
    (join-js
      (str "const nextExpanded=!" "$" expanded-signal)
      (str "$" expanded-signal "=nextExpanded")
      (str "@get('" (resource-group-path resource-type) "')"))))

(defn- cursor-stack-signal
  [resource-type]
  (signal-name resource-type :cursor-stack))

(defn- count-signal
  [resource-type]
  (signal-name resource-type :count))

(defn- count-status-signal
  [resource-type]
  (signal-name resource-type :count-status))

(defn- count-time-signal
  [resource-type]
  (signal-name resource-type :count-time))

(defn- count-version-signal
  [resource-type]
  (signal-name resource-type :count-version))

(defn- count-applied-version-signal
  [resource-type]
  (signal-name resource-type :count-applied-version))

(defn first-page-js
  [resource-type]
  (join-js
    (str "$" (cursor-stack-signal resource-type) "=[]")
    (str "@get('" (resource-group-path resource-type) "')")))

(defn prev-page-js
  [resource-type]
  (let [signal-name (cursor-stack-signal resource-type)]
    (join-js
      (str "if($" signal-name ".length){$" signal-name "=" "$" signal-name ".slice(0,-1)}")
      (str "@get('" (resource-group-path resource-type) "')"))))

(defn next-page-js
  [resource-type cursor-token]
  (let [signal-name (cursor-stack-signal resource-type)]
    (join-js
      (str "$" signal-name "=[..." "$" signal-name ", " (js-literal cursor-token) "]")
      (str "@get('" (resource-group-path resource-type) "')"))))

(defn toggle-expanded-resource-js
  [resource]
  (let [resource-key (explorer/resource-key resource)]
    (join-js
      (str "if(($expandedKeys||[]).includes(" (js-literal resource-key) "))"
           "{$expandedKeys=$expandedKeys.filter((value)=>value!=="
           (js-literal resource-key)
           ")}"
           "else{$expandedKeys=[...($expandedKeys||[]),"
           (js-literal resource-key)
           "]}")
      (str "@get('" (resource-node-path resource) "')"))))

(defn toggle-expanded-section-js
  [{:keys [section-key] :as group}]
  (join-js
    (str "if(($expandedSectionKeys||[]).includes(" (js-literal section-key) "))"
         "{$expandedSectionKeys=$expandedSectionKeys.filter((value)=>value!=="
         (js-literal section-key)
         ")}"
         "else{$expandedSectionKeys=[...($expandedSectionKeys||[]),"
         (js-literal section-key)
         "]}")
    (str "@get('" (resource-section-path group) "')")))

(defn- nested-stack-expression
  [section-key]
  (str "((($nestedPrev||{})[" (js-literal section-key) "])||[])"))

(defn nested-first-page-js
  [{:keys [section-key] :as group}]
  (join-js
    (str "$nestedPrev={...($nestedPrev||{}), [" (js-literal section-key) "]: []}")
    (str "@get('" (resource-section-path group) "')")))

(defn nested-prev-page-js
  [{:keys [section-key] :as group}]
  (let [stack-expr (nested-stack-expression section-key)]
    (join-js
      (str "$nestedPrev={...($nestedPrev||{}), [" (js-literal section-key) "]: "
           stack-expr
           ".slice(0,-1)}")
      (str "@get('" (resource-section-path group) "')"))))

(defn nested-next-page-js
  [{:keys [section-key] :as group} cursor-token]
  (let [stack-expr (nested-stack-expression section-key)]
    (join-js
      (str "$nestedPrev={...($nestedPrev||{}), [" (js-literal section-key) "]: [..."
           stack-expr
           ", "
           (js-literal cursor-token)
           "]}")
      (str "@get('" (resource-section-path group) "')"))))

(defn- format-count
  [n]
  (format "%,d" (long n)))

(defn- pagination-summary
  [page-start page-end total time]
  (str (if (pos? page-end)
         (str page-start "–" page-end)
         "0")
       " of "
       (cond
         (number? total) (format-count total)
         (string? total) total
         :else           "...")
       (when time
         (str " (" (explorer/human-duration time) ")"))))

(defn count-text-expression
  [resource-type]
  (let [count-name  (count-signal resource-type)
        time-name   (count-time-signal resource-type)
        status-name (count-status-signal resource-type)]
    (str "(() => {"
         "const total=$" count-name ";"
         "const time=$" time-name ";"
         "const status=$" status-name ";"
         "if(typeof total==='number'){"
         "return total.toLocaleString() + (status==='done' ? '' : '…') + (time ? ' (' + time + ')' : '');"
         "};"
         "if(status==='error'){return 'error'};"
         "return '...';"
         "})()")))

(defn- pagination-summary-expression
  [resource-type page-start page-end time]
  (let [count-name  (count-signal resource-type)
        status-name (count-status-signal resource-type)
        prefix      (str (if (pos? page-end)
                           (str page-start "–" page-end)
                           "0")
                         " of ")
        suffix      (str " (" (or (explorer/human-duration time) "0.00ms") ")")]
    (str "(() => {"
         "const total=$" count-name ";"
         "const status=$" status-name ";"
         "const totalText=(typeof total==='number') ? (total.toLocaleString() + (status==='done' ? '' : '…')) : "
         "(status==='error' ? 'error' : '...');"
         "return "
         (js-literal prefix)
         " + totalText + "
         (js-literal suffix)
         ";"
         "})()")))

(defn- active?
  [expected actual]
  (= expected actual))

(defn- selected-resource?
  [selected-resource resource]
  (and selected-resource
       (= (:type selected-resource) (:type resource))
       (= (:id selected-resource) (:id resource))))

(defn- type-badge
  [resource-type]
  [:span.type-badge {:class (type-class resource-type)}])

(defn- resource-caption
  [resource]
  (let [display-name (:display-name resource)
        resource-id  (:id resource)]
    [:span.resource-caption
     [:span.resource-caption__name display-name]
     (when (and display-name (not= display-name resource-id))
       [:span.resource-caption__id resource-id])]))

(defn subject-panel
  [{:keys [current-subject permission permissions quick-subjects user-page]}]
  (panel-shell
    "Subjects"
    [:div.active-summary.active-summary--subject
     [:span.active-summary__label "Active subject"]
     [:span.active-summary__value current-subject]]
    [:div.panel-section
     [:p.panel-label "Permission"]
     [:div.chip-row
      (for [perm permissions]
        [:button.chip
         {:class          (when (active? perm permission) "chip--active")
          "data-on:click" (select-permission-js perm)}
         (name perm)])]]
    [:div.panel-section
     [:p.panel-label "Quick Subjects"]
     [:div.button-stack.button-stack--inline
      (for [{:keys [id label]} quick-subjects]
        [:button.subject-button
         {:class          (when (active? id current-subject) "subject-button--active")
          "data-on:click" (select-subject-js id)}
         label])]]
    [:div.panel-section
     [:div.section-header
      [:div
       [:p.panel-label "Known Users"]
       [:p.section-meta
        (pagination-summary
          (:page-start user-page)
          (:page-end user-page)
          (:total user-page)
          (:time user-page))]]]
     [:div.pagination-row
      [:button.pagination-button
       {:disabled        (not (:has-prev? user-page))
        "data-on:click"  "$userPage=Math.max(0, ($userPage || 0) - 1); @get('/sse/subject-panel')"}
       "Prev"]
      [:button.pagination-button
       {:disabled        (not (:has-next? user-page))
        "data-on:click"  "$userPage=($userPage || 0) + 1; @get('/sse/subject-panel')"}
       "Next"]]
     [:div.list-stack
      (for [user-id (:items user-page)]
        [:button.list-item
         {:class          (when (active? user-id current-subject) "list-item--active")
          "data-on:click" (select-subject-js user-id)}
         (type-badge :user)
         [:span.list-item__text user-id]])]]))

(declare render-resource-node)

(defn- section-count-text
  [{:keys [expanded? page-start page-end total time]}]
  (if expanded?
    (pagination-summary page-start page-end total time)
    (str (format-count total) " total")))

(defn- render-child-group
  [selected-resource {:keys [resource-type expanded? page-start page-end page-number items next-cursor total error time section-key] :as group}]
  [:div.relationship-group {:id (resource-section-dom-id section-key)}
   [:div.group-card__header
    [:button.group-card__toggle
     {"data-on:click" (toggle-expanded-section-js group)}
     [:span.group-card__caret (if expanded? "▾" "▸")]
     (type-badge resource-type)
     [:span.relationship-group__title (str (name resource-type) "s")]]
    [:div.group-card__stats
     [:span.relationship-group__count (section-count-text
                                        {:expanded? expanded?
                                         :page-start page-start
                                         :page-end   page-end
                                         :total      total
                                         :time       time})]]]
   (when expanded?
     [:div.group-card__body
      [:div.group-card__meta
       [:span.tree-meta__time (str "Page " page-number)]
       (when error
         [:span.tree-meta__error error])]
      [:div.pagination-row
       [:button.pagination-button
        {"data-on:click" (nested-first-page-js group)
         :disabled       (= 1 page-number)}
        "First"]
       [:button.pagination-button
        {"data-on:click" (nested-prev-page-js group)
         :disabled       (= 1 page-number)}
        "Prev"]
       [:button.pagination-button
        {"data-on:click" (when next-cursor (nested-next-page-js group next-cursor))
         :disabled       (nil? next-cursor)}
        "Next"]]
      (if error
        [:div.error-block error]
        (if (seq items)
          [:div.relationship-group__items
           (for [child items]
             (render-resource-node selected-resource child))]
          [:div.empty-state "No resources on this page."]))])])

(defn- render-resource-children
  [selected-resource node]
  (when-let [{:keys [groups error]} (:children node)]
    [:div.tree-children
     (when error
       [:div.tree-meta
        [:span.tree-meta__error error]])
     (for [group groups]
       (render-child-group selected-resource group))]))

(defn render-resource-node
  [selected-resource resource]
  (let [expandable?   (:expandable? resource)
        has-children? (or expandable? (contains? resource :children))
        expanded?     (:expanded? resource)]
    [:div.resource-node {:id (resource-node-dom-id resource)}
     [:div.resource-node__row
      [:button.expand-toggle
       {:disabled        (not has-children?)
        "data-on:click"  (when has-children? (toggle-expanded-resource-js resource))}
       (cond
         (not has-children?) "·"
         expanded? "▾"
         :else "▸")]
      [:button.resource-button
       {:class          (when (selected-resource? selected-resource resource) "resource-button--active")
        "data-on:click" (select-resource-js resource)}
       (type-badge (:type resource))
       (resource-caption resource)]]
     (when expanded?
       (render-resource-children selected-resource resource))]))

(defn- render-group
  [selected-resource {:keys [resource-type expanded? page-start page-end page-number items next-cursor error time]}]
  [:div.group-card
   {:id (resource-group-dom-id resource-type)}
   [:div.group-card__header
    [:button.group-card__toggle
     {"data-on:click" (toggle-group-js resource-type)}
     [:span.group-card__caret (if expanded? "▾" "▸")]
     (type-badge resource-type)
     [:span.group-card__title (str (name resource-type) "s")]]
    [:div.group-card__stats
     [:span.group-card__count
      [:span {"data-text" (count-text-expression resource-type)} "..."]]
     (when expanded?
       [:span.group-card__range
        [:span {"data-text" (pagination-summary-expression resource-type page-start page-end time)}
         (pagination-summary page-start page-end nil time)]])]]
   (when expanded?
     [:div.group-card__body
      [:div.group-card__meta
       [:span.tree-meta__time (str "Page " page-number)]
       (when error
          [:span.tree-meta__error error])]
      [:div.pagination-row
       [:button.pagination-button
        {"data-on:click" (first-page-js resource-type)
         :disabled       (= 1 page-number)}
        "First"]
       [:button.pagination-button
        {"data-on:click" (prev-page-js resource-type)
         :disabled       (= 1 page-number)}
        "Prev"]
       [:button.pagination-button
        {"data-on:click" (when next-cursor (next-page-js resource-type next-cursor))
         :disabled       (nil? next-cursor)}
        "Next"]]
      (if (seq items)
        [:div.list-stack
         (for [resource items]
           (render-resource-node selected-resource resource))]
        [:div.empty-state "No resources on this page."])])])

(defn resource-panel-summary-node
  [{:keys [subject-id permission]}]
  [:div.panel-summary {:id resource-panel-summary-dom-id}
   [:span.panel-summary__value subject-id]
   [:span.panel-summary__separator "·"]
   [:span.panel-summary__value (str ":" (name permission))]])

(defn resource-panel-summary
  [{:keys [subject-id permission] :as panel-state}]
  (render-html (resource-panel-summary-node panel-state)))

(defn resource-panel
  [{:keys [groups selected-resource subject-id permission]}]
  (panel-shell
    "Resources"
    (resource-panel-summary-node {:subject-id subject-id
                                  :permission permission})
    (for [group groups]
      (render-group selected-resource group))))

(defn resource-group-fragment
  [selected-resource group]
  (render-html (render-group selected-resource group)))

(defn resource-node-fragment
  [selected-resource resource]
  (render-html (render-resource-node selected-resource resource)))

(defn resource-section-fragment
  [selected-resource group]
  (render-html (render-child-group selected-resource group)))

(defn detail-panel
  [{:keys [resource current-subject permissions error]}]
  (if-not resource
    (empty-panel "Detail" "Select a resource to inspect.")
    (panel-shell
      "Detail"
      [:div.panel-section
       [:div.detail-header
        (type-badge (:type resource))
        [:div
         [:p.detail-header__title (str (name (:type resource)))]
         [:p.detail-header__subtitle (or (:display-name resource) (:id resource))]
         (when (and (:display-name resource)
                    (not= (:display-name resource) (:id resource)))
           [:p.detail-header__id (:id resource)])]]]
      (if error
        [:div.error-block error]
        (for [{:keys [permission subjects time error]} permissions]
          [:div.panel-section
           [:div.section-header
            [:div
             [:p.panel-label (str ":" (name permission))]
             [:p.section-meta (str (count subjects) " subjects")]]
            (when time
              [:div.pagination-hint (explorer/human-duration time)])]
           (if error
             [:div.error-block error]
             (if (seq subjects)
               [:div.list-stack
                (for [{:keys [type id]} subjects]
                  [:button.list-item
                   {:class          (when (active? id current-subject) "list-item--active")
                    "data-on:click" (select-subject-js id)}
                   (type-badge type)
                   [:span.list-item__text id]])]
               [:div.empty-state "No subjects found for this permission."]))])))))

(defn schema-graph-panel
  [{:keys [schema-text]}]
  (render-html
    [:div.panel-card.panel-card--graph
     [:div.panel-heading
      [:p.panel-kicker "Schema"]]
     [:div.schema-panel
      [:section.schema-panel__pane
       [:div.section-header
        [:div
         [:p.panel-label "Spice Schema"]
         [:p.section-meta "Seeded schema source"]]]
       [:pre.schema-code
        [:code schema-text]]]
      [:section.schema-panel__pane
       [:div.section-header
        [:div
         [:p.panel-label "Schema Graph"]
         [:p.section-meta "Resources, permissions, and relation paths"]]]
       [:div#schema-graph-canvas.graph-canvas]]]]))
