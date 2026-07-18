(ns audit-time-machine.domain
  (:require [clojure.string :as str]))

(def open-statuses #{:finding.status/open :finding.status/reopened})

(defn blank-value? [value]
  (or (nil? value) (and (string? value) (str/blank? value))))

(defn closure-errors
  [{:keys [current-status evidence-ids reviewer reason scope]}]
  (cond-> []
    (not (contains? open-statuses current-status))
    (conj {:field :finding/status
           :message "Only an open or reopened finding can close"})

    (empty? evidence-ids)
    (conj {:field :decision/evidence
           :message "At least one evidence item is required"})

    (blank-value? reviewer)
    (conj {:field :decision/reviewer :message "Reviewer is required"})

    (blank-value? reason)
    (conj {:field :decision/reason :message "Closure reason is required"})

    (blank-value? scope)
    (conj {:field :decision/scope :message "Declared scope is required"})))

(defn reopen-errors
  [{:keys [current-status evidence-ids reviewer reason scope]}]
  (cond-> []
    (not= :finding.status/closed current-status)
    (conj {:field :finding/status
           :message "Only a closed finding can reopen"})

    (empty? evidence-ids)
    (conj {:field :decision/evidence
           :message "At least one later evidence item is required"})

    (blank-value? reviewer)
    (conj {:field :decision/reviewer :message "Reviewer is required"})

    (blank-value? reason)
    (conj {:field :decision/reason :message "Reopening reason is required"})

    (blank-value? scope)
    (conj {:field :decision/scope :message "Declared scope is required"})))

(defn create-finding-errors [{:keys [finding-id title asset severity]}]
  (cond-> []
    (blank-value? finding-id) (conj {:field :finding/id :message "Finding ID is required"})
    (blank-value? title) (conj {:field :finding/title :message "Title is required"})
    (blank-value? asset) (conj {:field :finding/asset :message "Asset is required"})
    (nil? severity) (conj {:field :finding/severity :message "Severity is required"})))

(defn add-evidence-errors [{:keys [finding-id evidence-id note scope collected-at]}]
  (cond-> []
    (blank-value? finding-id) (conj {:field :finding/id :message "Finding ID is required"})
    (blank-value? evidence-id) (conj {:field :evidence/id :message "Evidence ID is required"})
    (blank-value? note) (conj {:field :evidence/note :message "Evidence note is required"})
    (blank-value? scope) (conj {:field :evidence/scope :message "Evidence scope is required"})
    (nil? collected-at) (conj {:field :evidence/collected-at :message "Collection time is required"})))

(defn provenance [actor command request-id]
  {:db/id "datomic.tx"
   :tx/actor actor
   :tx/command command
   :tx/request-id request-id})

(defn create-finding-tx
  [{:keys [finding-id title asset severity actor request-id]}]
  [{:finding/id finding-id
    :finding/title title
    :finding/status :finding.status/open
    :finding/asset asset
    :finding/severity severity}
   (provenance actor :command/create-finding request-id)])

(defn add-evidence-tx
  [{:keys [finding-id evidence-id note scope collected-at file-path
           original-name media-type byte-size sha256 actor request-id]}]
  [(cond-> {:evidence/id evidence-id
            :evidence/finding [:finding/id finding-id]
            :evidence/note note
            :evidence/scope scope
            :evidence/collected-at collected-at}
     file-path (assoc :evidence/file-path file-path
                      :evidence/original-name original-name
                      :evidence/media-type media-type
                      :evidence/byte-size byte-size
                      :evidence/sha256 sha256))
   (provenance actor :command/add-evidence request-id)])

(defn decision-tx
  [{:keys [finding-id expected-status evidence-ids reviewer reason scope
           actor request-id decision-id decision-type new-status command]}]
  [[:db/cas [:finding/id finding-id] :finding/status expected-status new-status]
   {:decision/id decision-id
    :decision/type decision-type
    :decision/finding [:finding/id finding-id]
    :decision/evidence (mapv (fn [id] [:evidence/id id]) evidence-ids)
    :decision/reviewer reviewer
    :decision/reason reason
    :decision/scope scope}
   (provenance actor command request-id)])

(defn close-tx [command]
  (decision-tx (assoc command
                      :decision-type :decision.type/close
                      :new-status :finding.status/closed
                      :command :command/close-finding)))

(defn reopen-tx [command]
  (decision-tx (assoc command
                      :decision-type :decision.type/reopen
                      :new-status :finding.status/reopened
                      :command :command/reopen-finding)))
