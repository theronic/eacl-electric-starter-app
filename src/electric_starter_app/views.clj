(ns electric-starter-app.views
  (:require [hiccup2.core :as h])
  (:import [java.util Base64]))

(defn truncate-cursor [cursor-str max-len]
  (if (and (string? cursor-str) (> (count cursor-str) max-len))
    (str (subs cursor-str 0 max-len) "...")
    (str cursor-str)))

(defn- format-elapsed [nanos]
  (when nanos
    (format "%.1fms" (/ (double nanos) 1000000.0))))

(defn- b64-encode [^String s]
  (.encodeToString (Base64/getUrlEncoder) (.getBytes s "UTF-8")))

(defn- encode-cursor [cursor]
  (when cursor (b64-encode (pr-str cursor))))

(defn count-element
  "Renders a span with an id for streaming count updates."
  [id cnt]
  (str (h/html [:span {:id id} (str cnt)])))

(defn empty-panel [panel-id message]
  (str (h/html [:div {:id panel-id} [:p message]])))

;; Datastar uses colon syntax: data-on:click, data-class:selected
;; Hiccup requires string keys for colons in attribute names.
;; Datastar _ prefix = local-only signal (not sent to server).

;; --- Pagination ---

(defn- cursor-pagination-buttons
  "Renders First, Prev, and Next buttons using client-side cursor stack.
   prev-signal: name of the Datastar local signal holding the prev stack (e.g. \"_userAccountsPrev\")
   current-cursor-enc: base64 cursor string that produced the current page (nil for first page)
   next-cursor: the opaque cursor map for the next page (nil if no more pages)"
  [endpoint prev-signal current-cursor-enc next-cursor]
  (let [next-enc (encode-cursor next-cursor)
        next-url (if next-enc (str endpoint "?cursor=" next-enc) endpoint)]
    [:div.pagination
     ;; First: clear prev stack, fetch first page
     [:button {"data-on:click"
               (str "$" prev-signal ".length = 0; @get('" endpoint "')")}
      "<< First"]
     ;; Prev: pop from stack, fetch with popped cursor
     [:button (cond-> {"data-on:click"
                       (str "const c = $" prev-signal ".pop() || '';"
                            " @get('" endpoint "' + (c ? '?cursor=' + c : ''))")}
               (nil? current-cursor-enc) (assoc :disabled true))
      "< Prev"]
     ;; Next: push current cursor to stack, fetch with next cursor
     [:button (cond-> {"data-on:click"
                       (str "$" prev-signal ".push('" (or current-cursor-enc "") "');"
                            " @get('" next-url "')")}
               (nil? next-cursor) (assoc :disabled true))
      "Next >"]]))

(defn- offset-pagination-buttons [endpoint page total page-size]
  (let [has-more? (> total (* page page-size))]
    [:div.pagination
     [:button {"data-on:click" (str "@get('" endpoint "?page=1')")} "<< First"]
     [:button (cond-> {"data-on:click" (str "@get('" endpoint "?page=" (max 1 (dec page)) "')")}
               (<= page 1) (assoc :disabled true))
      "< Prev"]
     [:button (cond-> {"data-on:click" (str "@get('" endpoint "?page=" (inc page) "')")}
               (not has-more?) (assoc :disabled true))
      "Next >"]]))

;; --- Panel 1: Users ---

(defn users-panel [users page total-users selected-user-id total-servers]
  (let [page-size 50]
    (str
      (h/html
        [:div {:id "panel-users"}
         [:h2 (str total-users " Users")]
         [:h3 {:id "total-count"} (str "Total Servers: " total-servers)]
         [:p "Selected: " [:span {:data-text "$userId"}]]
         [:button {"data-on:click" (str "$userId='super-user'; $accountId=''; $serverId='';"
                                        " $_userAccountsPrev.length=0; $_userServersPrev.length=0; $_accountServersPrev.length=0;"
                                        " @get('/sse/user-accounts'); @get('/sse/user-servers');"
                                        " @get('/sse/account-servers'); @get('/sse/server-subjects')")}
          "Select Super User"]
         (offset-pagination-buttons "/sse/users" page total-users page-size)
         [:ul
          (for [user users]
            (let [uid (str (:eacl/id user))]
              [:li {"data-on:click"      (str "$userId='" uid "'; $accountId=''; $serverId='';"
                                              " $_userAccountsPrev.length=0; $_userServersPrev.length=0; $_accountServersPrev.length=0;"
                                              " @get('/sse/user-accounts'); @get('/sse/user-servers');"
                                              " @get('/sse/account-servers'); @get('/sse/server-subjects')")
                    "data-class:selected" (str "$userId == '" uid "'")}
               (str "User " uid)]))]]))))

;; --- Panel 2: User Accounts ---

(defn user-accounts-panel [accounts current-cursor-enc next-cursor elapsed account-id user-id endpoint]
  (str
    (h/html
      [:div {:id "panel-user-accounts"}
       [:h2 [:span {:id "panel-user-accounts-count"} (str (count accounts))] " Accounts for " user-id]
       [:p (format-elapsed elapsed)]
       (cursor-pagination-buttons endpoint "_userAccountsPrev" current-cursor-enc next-cursor)
       [:ul
        (for [account accounts]
          (let [aid (str (:eacl/id account))]
            [:li {"data-on:click"      (str "$accountId='" aid "'; $serverId='';"
                                            " $_accountServersPrev.length=0;"
                                            " @get('/sse/account-servers'); @get('/sse/server-subjects')")
                  "data-class:selected" (str "$accountId == '" aid "'")}
             (str "Account " aid)]))]])))

;; --- Panel 3: User Servers ---

(defn user-servers-panel [servers current-cursor-enc next-cursor elapsed server-id user-id endpoint]
  (str
    (h/html
      [:div {:id "panel-user-servers"}
       [:h2 [:span {:id "panel-user-servers-count"} (str (count servers))] " Servers for " user-id]
       [:p (format-elapsed elapsed)]
       (cursor-pagination-buttons endpoint "_userServersPrev" current-cursor-enc next-cursor)
       [:ul
        (for [server servers]
          (let [sid (str (:eacl/id server))]
            [:li {"data-on:click"      (str "$serverId='" sid "';"
                                            " @get('/sse/server-subjects')")
                  "data-class:selected" (str "$serverId == '" sid "'")}
             (str (:server/name server) " (" sid ")")]))]])))

;; --- Panel 4: Account Servers ---

(defn account-servers-panel [servers current-cursor-enc next-cursor elapsed server-id account-id endpoint]
  (str
    (h/html
      [:div {:id "panel-account-servers"}
       [:h2 [:span {:id "panel-account-servers-count"} (str (count servers))] " Servers for acct " account-id]
       [:p (format-elapsed elapsed)]
       (cursor-pagination-buttons endpoint "_accountServersPrev" current-cursor-enc next-cursor)
       [:ul
        (for [server servers]
          (let [sid (str (:eacl/id server))]
            [:li {"data-on:click"      (str "$serverId='" sid "';"
                                            " @get('/sse/server-subjects')")
                  "data-class:selected" (str "$serverId == '" sid "'")}
             (str (:server/name server) " (" sid ")")]))]])))

;; --- Panel 5: Server Subjects ---

(defn server-subjects-panel [subjects user-id server-id]
  (str
    (h/html
      [:div {:id "panel-server-subjects"}
       [:h2 (str (count subjects) " Subjects for " server-id)]
       [:p "Users who can :view this server:"]
       [:ul
        (for [subject subjects]
          (let [uid (str (:id subject))]
            [:li {"data-on:click"      (str "$userId='" uid "'; $accountId=''; $serverId='';"
                                            " $_userAccountsPrev.length=0; $_userServersPrev.length=0; $_accountServersPrev.length=0;"
                                            " @get('/sse/user-accounts'); @get('/sse/user-servers');"
                                            " @get('/sse/account-servers'); @get('/sse/server-subjects')")
                  "data-class:selected" (str "$userId == '" uid "'")}
             (str (:type subject) " " uid)]))]])))
