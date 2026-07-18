(ns audit-time-machine.db
  (:require [clojure.edn :as edn]
            [clojure.java.io :as io]
            [datomic.client.api :as d]))

(def finding-pattern
  [:db/id :finding/id :finding/title :finding/status :finding/asset :finding/severity])

(def evidence-pattern
  [:db/id :evidence/id :evidence/note :evidence/scope :evidence/collected-at
   :evidence/file-path :evidence/original-name :evidence/media-type
   :evidence/byte-size :evidence/sha256])

(def decision-pattern
  [:db/id :decision/id :decision/type :decision/reviewer :decision/reason
   :decision/scope {:decision/evidence evidence-pattern}])

(defn client [{:datomic/keys [system storage-dir]}]
  (d/client {:server-type :datomic-local
             :system system
             :storage-dir storage-dir}))

(defn schema []
  (-> "datomic/schema.edn" io/resource slurp edn/read-string))

(defn connect!
  [{:datomic/keys [db-name] :as config}]
  (let [client (client config)]
    (d/create-database client {:db-name db-name})
    (let [conn (d/connect client {:db-name db-name})]
      (d/transact conn {:tx-data (schema)})
      conn)))

(defn connect-existing!
  [{:datomic/keys [db-name] :as config}]
  (d/connect (client config) {:db-name db-name}))

(defn transact! [conn tx-data]
  (d/transact conn {:tx-data tx-data}))

(defn basis-t [tx-report]
  (:t (:db-after tx-report)))

(defn finding-in [db-value finding-id]
  (d/pull db-value finding-pattern [:finding/id finding-id]))

(defn finding [conn finding-id]
  (finding-in (d/db conn) finding-id))

(defn finding-as-of [conn finding-id basis]
  (finding-in (d/as-of (d/db conn) basis) finding-id))

(defn findings [conn]
  (->> (d/q '[:find (pull ?f [:finding/id :finding/title :finding/status :finding/asset :finding/severity])
              :where [?f :finding/id]]
            (d/db conn))
       (map first)
       (sort-by :finding/id)))

(defn evidence-for-finding-in [db-value finding-id]
  (->> (d/q '[:find (pull ?e [*])
              :in $ ?finding-id
              :where
              [?f :finding/id ?finding-id]
              [?e :evidence/finding ?f]]
            db-value finding-id)
       (map first)
       (sort-by :evidence/collected-at)))

(defn evidence-for-finding [conn finding-id]
  (evidence-for-finding-in (d/db conn) finding-id))

(defn evidence-by-id [conn evidence-id]
  (d/pull (d/db conn) (conj evidence-pattern {:evidence/finding [:finding/id]})
          [:evidence/id evidence-id]))

(defn request-exists? [conn request-id]
  (boolean
   (ffirst
    (d/q '[:find ?tx
           :in $ ?request-id
           :where [?tx :tx/request-id ?request-id]]
         (d/db conn) request-id))))

(defn decisions-for-finding-in [db-value finding-id]
  (->> (d/q '[:find (pull ?decision
                            [:db/id :decision/id :decision/type
                             :decision/reviewer :decision/reason :decision/scope
                             {:decision/evidence
                              [:evidence/id :evidence/note :evidence/scope
                               :evidence/collected-at :evidence/sha256]}])
                      ?tx ?instant ?actor ?command
               :in $ ?finding-id
               :where
               [?finding :finding/id ?finding-id]
               [?decision :decision/finding ?finding ?tx]
               [?tx :db/txInstant ?instant]
               [?tx :tx/actor ?actor]
               [?tx :tx/command ?command]]
            db-value finding-id)
       (map (fn [[decision tx instant actor command]]
              (assoc decision
                     :finding/id finding-id
                     :transaction/id tx
                     :transaction/instant instant
                     :transaction/actor actor
                     :transaction/command command)))
       (sort-by :transaction/instant)))

(defn decisions-for-finding [conn finding-id]
  (decisions-for-finding-in (d/db conn) finding-id))

(defn transaction-t [conn tx-id]
  (some-> (d/tx-range conn {:start tx-id :limit 1}) first :t))

(defn decisions-with-basis [conn finding-id]
  (mapv #(assoc % :transaction/basis-t
                (transaction-t conn (:transaction/id %)))
        (decisions-for-finding conn finding-id)))

(defn status-history [conn finding-id]
  (->> (d/q '[:find ?status ?tx ?instant ?actor ?command ?added
              :in $ ?finding-id
              :where
              [?finding :finding/id ?finding-id]
              [?finding :finding/status ?status ?tx ?added]
              [?tx :db/txInstant ?instant]
              [?tx :tx/actor ?actor]
              [?tx :tx/command ?command]]
            (d/history (d/db conn)) finding-id)
       (map (fn [[status tx instant actor command added]]
              {:finding/status status
               :transaction/id tx
               :transaction/instant instant
               :transaction/actor actor
               :transaction/command command
               :datom/added? added}))
       (sort-by (juxt :transaction/instant :datom/added?))))
