(ns audit-time-machine.service
  (:require [audit-time-machine.db :as db]
            [audit-time-machine.domain :as domain]))

(defn- transact-result [conn tx-data]
  (let [report (db/transact! conn tx-data)]
    {:ok? true :basis-t (db/basis-t report) :tx-report report}))

(defn- duplicate-request-result [conn request-id]
  (when (and request-id (db/request-exists? conn request-id))
    {:ok? false
     :errors [{:field :tx/request-id :message "This request was already processed"}]}))

(defn create-finding! [conn command]
  (let [errors (domain/create-finding-errors command)]
    (cond
      (seq errors) {:ok? false :errors errors}
      :else (or (duplicate-request-result conn (:request-id command))
                (transact-result conn (domain/create-finding-tx command))))))

(defn add-evidence! [conn command]
  (let [errors (domain/add-evidence-errors command)]
    (cond
      (seq errors) {:ok? false :errors errors}
      (nil? (db/finding conn (:finding-id command)))
      {:ok? false :errors [{:field :finding/id :message "Finding does not exist"}]}
      :else (or (duplicate-request-result conn (:request-id command))
                (transact-result conn (domain/add-evidence-tx command))))))

(defn- evidence-errors [conn finding-id evidence-ids]
  (->> evidence-ids
       (keep (fn [evidence-id]
               (let [evidence (db/evidence-by-id conn evidence-id)]
                 (cond
                   (nil? evidence)
                   {:field :decision/evidence
                    :message (str "Evidence " evidence-id " does not exist")}

                   (not= finding-id (get-in evidence [:evidence/finding :finding/id]))
                   {:field :decision/evidence
                    :message (str "Evidence " evidence-id " belongs to another finding")}))))
       vec))

(defn- decide! [conn command error-fn tx-fn]
  (let [finding (db/finding conn (:finding-id command))
        command (assoc command :current-status (:finding/status finding))
        errors (into (error-fn command)
                     (evidence-errors conn (:finding-id command) (:evidence-ids command)))]
    (cond
      (nil? finding) {:ok? false :errors [{:field :finding/id :message "Finding does not exist"}]}
      (seq errors) {:ok? false :errors errors}
      :else (or (duplicate-request-result conn (:request-id command))
                (transact-result conn (tx-fn command))))))

(defn close-finding! [conn command]
  (decide! conn command domain/closure-errors domain/close-tx))

(defn reopen-finding! [conn command]
  (decide! conn command domain/reopen-errors domain/reopen-tx))
