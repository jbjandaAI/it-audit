(ns audit-time-machine.web
  (:require [audit-time-machine.db :as db]
            [audit-time-machine.evidence :as evidence]
            [audit-time-machine.service :as service]
            [audit-time-machine.views :as views]
            [clojure.string :as str]
            [datomic.client.api :as d]
            [reitit.ring :as ring]
            [ring.middleware.keyword-params :refer [wrap-keyword-params]]
            [ring.middleware.multipart-params :refer [wrap-multipart-params]]
            [ring.middleware.params :refer [wrap-params]])
  (:import [java.time Instant LocalDateTime ZoneId]
           [java.util Date UUID]))

(defn html-response
  ([body] (html-response 200 body))
  ([status body]
   {:status status
    :headers {"content-type" "text/html; charset=utf-8"}
    :body body}))

(defn redirect [location]
  {:status 303 :headers {"location" location} :body ""})

(defn request-uuid [value]
  (try (UUID/fromString value) (catch Exception _ (UUID/randomUUID))))

(defn parse-basis [value]
  (try (Long/parseLong value) (catch Exception _ nil)))

(defn parse-instant [value]
  (try
    (Date/from
     (if (str/ends-with? value "Z")
       (Instant/parse value)
       (.toInstant (.atZone (LocalDateTime/parse value) (ZoneId/systemDefault)))))
    (catch Exception _ nil)))

(defn evidence-ids [value]
  (cond
    (nil? value) []
    (string? value) [value]
    (sequential? value) (vec value)
    :else []))

(defn finding-or-404 [conn finding-id handler]
  (if-let [finding (db/finding conn finding-id)]
    (handler finding)
    (html-response 404 (views/page "Not found" [:div.card [:h1 "Finding not found"]]))))

(defn list-handler [{:keys [conn]}]
  (fn [_] (html-response (views/findings-page (db/findings conn)))))

(defn create-get-handler [_]
  (fn [_] (html-response (views/finding-form {} nil))))

(def severities #{:finding.severity/low :finding.severity/medium
                  :finding.severity/high :finding.severity/critical})

(defn create-command [config params]
  (let [severity (keyword "finding.severity" (:severity params))]
    {:finding-id (:finding-id params)
     :title (:title params)
     :asset (:asset params)
     :severity (when (contains? severities severity) severity)
     :actor (:demo/actor config)
     :request-id (request-uuid (:request-id params))}))

(defn create-post-handler [{:keys [conn config]}]
  (fn [request]
    (let [params (:params request)
          command (create-command config params)]
      (try
        (let [result (service/create-finding! conn command)]
          (if (:ok? result)
            (redirect (str "/findings/" (:finding-id command)))
            (html-response 422 (views/finding-form params (:errors result)))))
        (catch Exception exception
          (html-response 422
                         (views/finding-form
                          params [{:message (or (ex-message exception) "Could not create finding")}])))))))

(defn detail-handler [{:keys [conn]}]
  (fn [request]
    (let [finding-id (get-in request [:path-params :id])
          basis (some-> (get-in request [:params :as-of]) parse-basis)
          db-value (if basis (d/as-of (d/db conn) basis) (d/db conn))
          finding (db/finding-in db-value finding-id)]
      (if finding
        (let [decisions (->> (db/decisions-with-basis conn finding-id)
                             (filter #(or (nil? basis)
                                          (<= (:transaction/basis-t %) basis))))]
          (html-response
           (views/finding-page finding
                               (db/evidence-for-finding-in db-value finding-id)
                               decisions basis)))
        (html-response 404 (views/page "Not found" [:div.card [:h1 "Finding not found"]]))))))

(defn evidence-get-handler [{:keys [conn]}]
  (fn [request]
    (let [finding-id (get-in request [:path-params :id])]
      (finding-or-404 conn finding-id
                      #(html-response (views/evidence-form % {} nil))))))

(defn evidence-command [config finding-id params stored]
  (merge {:finding-id finding-id
          :evidence-id (:evidence-id params)
          :note (:note params)
          :scope (:scope params)
          :collected-at (parse-instant (:collected-at params))
          :actor (:demo/actor config)
          :request-id (request-uuid (:request-id params))}
         stored))

(defn evidence-post-handler [{:keys [conn config]}]
  (fn [request]
    (let [finding-id (get-in request [:path-params :id])
          params (:params request)]
      (finding-or-404
       conn finding-id
       (fn [finding]
         (let [stored (atom nil)]
           (try
             (reset! stored (evidence/save-upload! config (:file params)))
             (let [command (evidence-command config finding-id params @stored)
                   result (service/add-evidence! conn command)]
               (if (:ok? result)
                 (redirect (str "/findings/" finding-id))
                 (do
                   (evidence/delete-stored! @stored)
                   (html-response 422 (views/evidence-form finding params (:errors result))))))
             (catch Exception exception
               (evidence/delete-stored! @stored)
               (html-response 422
                              (views/evidence-form
                               finding params [{:message (or (ex-message exception)
                                                            "Could not store evidence")}]))))))))))

(defn decision-get-handler [{:keys [conn]} action]
  (fn [request]
    (let [finding-id (get-in request [:path-params :id])]
      (finding-or-404
       conn finding-id
       #(html-response (views/decision-form
                        % (db/evidence-for-finding conn finding-id) action {} nil))))))

(defn expected-status [value]
  (when-not (str/blank? value) (keyword "finding.status" value)))

(defn decision-command [config finding-id params]
  {:finding-id finding-id
   :expected-status (expected-status (:expected-status params))
   :evidence-ids (evidence-ids (:evidence-id params))
   :reviewer (:reviewer params)
   :reason (:reason params)
   :scope (:scope params)
   :actor (:demo/actor config)
   :request-id (request-uuid (:request-id params))
   :decision-id (UUID/randomUUID)})

(defn decision-post-handler [{:keys [conn config]} action]
  (fn [request]
    (let [finding-id (get-in request [:path-params :id])
          params (:params request)]
      (finding-or-404
       conn finding-id
       (fn [finding]
         (try
           (let [command (decision-command config finding-id params)
                 result ((if (= action :close)
                           service/close-finding!
                           service/reopen-finding!) conn command)]
             (if (:ok? result)
               (redirect (if (= action :close)
                           (str "/findings/" finding-id "/compare/" (:basis-t result))
                           (str "/findings/" finding-id)))
               (html-response 422
                              (views/decision-form finding
                                                   (db/evidence-for-finding conn finding-id)
                                                   action params (:errors result)))))
           (catch Exception exception
             (let [message (str "The finding changed before this command committed. "
                                (or (ex-message exception) "Reload and try again."))]
               (html-response
                409
                (views/decision-form (db/finding conn finding-id)
                                     (db/evidence-for-finding conn finding-id)
                                     action params [{:message message}]))))))))))

(defn compare-handler [{:keys [conn]}]
  (fn [request]
    (let [finding-id (get-in request [:path-params :id])
          basis (parse-basis (get-in request [:path-params :basis]))
          current (db/finding conn finding-id)
          historical (when basis (db/finding-as-of conn finding-id basis))]
      (if (and current historical)
        (html-response (views/compare-page current historical basis
                                           (db/decisions-with-basis conn finding-id)))
        (html-response 404 (views/page "Not found" [:div.card [:h1 "Comparison not found"]]))))))

(defn history-handler [{:keys [conn]}]
  (fn [request]
    (let [finding-id (get-in request [:path-params :id])]
      (finding-or-404
       conn finding-id
       #(html-response (views/history-page %
                                           (db/status-history conn finding-id)
                                           (db/decisions-with-basis conn finding-id)))))))

(defn download-handler [{:keys [conn config]}]
  (fn [request]
    (let [item (db/evidence-by-id conn (get-in request [:path-params :evidence-id]))
          file (evidence/contained-file config (:evidence/file-path item))]
      (if file
        {:status 200
         :headers {"content-type" (or (:evidence/media-type item) "application/octet-stream")
                   "content-disposition" (str "attachment; filename=\""
                                              (:evidence/original-name item) "\"")}
         :body file}
        {:status 404 :headers {"content-type" "text/plain"} :body "Evidence file not found"}))))

(defn app [system]
  (->
   (ring/ring-handler
    (ring/router
     [["/" {:get (fn [_] (redirect "/findings"))}]
      ["/findings" {:get (list-handler system)}]
      ["/findings/new" {:get (create-get-handler system)
                        :post (create-post-handler system)}]
      ["/findings/:id" {:get (detail-handler system)}]
      ["/findings/:id/evidence/new" {:get (evidence-get-handler system)
                                     :post (evidence-post-handler system)}]
      ["/findings/:id/close" {:get (decision-get-handler system :close)
                              :post (decision-post-handler system :close)}]
      ["/findings/:id/reopen" {:get (decision-get-handler system :reopen)
                               :post (decision-post-handler system :reopen)}]
      ["/findings/:id/compare/:basis" {:get (compare-handler system)}]
      ["/findings/:id/history" {:get (history-handler system)}]
      ["/evidence/:evidence-id/download" {:get (download-handler system)}]]
     {:conflicts nil})
    (ring/create-default-handler))
   wrap-keyword-params
   wrap-params
   (wrap-multipart-params {:max-file-size (get-in system [:config :evidence/max-bytes])})))
