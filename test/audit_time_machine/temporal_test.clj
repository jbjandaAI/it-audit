(ns audit-time-machine.temporal-test
  (:require [audit-time-machine.db :as db]
            [audit-time-machine.domain :as domain]
            [audit-time-machine.service :as service]
            [clojure.test :refer [deftest is testing]]
            [datomic.local :as local])
  (:import [java.nio.file Files]
           [java.time Instant]
           [java.util Date UUID]))

(defn request [] (UUID/randomUUID))

(defn command-base []
  {:actor "local-reviewer" :request-id (request)})

(defn test-config []
  (let [storage (str (Files/createTempDirectory
                      "audit-time-machine-test-"
                      (make-array java.nio.file.attribute.FileAttribute 0)))
        system (str "test-" (UUID/randomUUID))]
    {:datomic/system system
     :datomic/db-name "audit"
     :datomic/storage-dir storage}))

(defn create-finding! [conn finding-id]
  (service/create-finding!
   conn (merge (command-base)
               {:finding-id finding-id
                :title "Former contractor retains repository administration"
                :asset "acme/source-repository"
                :severity :finding.severity/high})))

(defn add-evidence! [conn finding-id evidence-id scope note]
  (service/add-evidence!
   conn (merge (command-base)
               {:finding-id finding-id
                :evidence-id evidence-id
                :note note
                :scope scope
                :collected-at (Date/from (Instant/now))})))

(deftest close-reopen-time-machine-test
  (let [config (test-config)
        conn (db/connect! config)]
    (try
      (is (:ok? (create-finding! conn "F-001")))
      (is (:ok? (add-evidence! conn "F-001" "E-001"
                               "acme/source-repository"
                               "Access list after account removal")))

      (let [close-result
            (service/close-finding!
             conn (merge (command-base)
                         {:finding-id "F-001"
                          :expected-status :finding.status/open
                          :evidence-ids ["E-001"]
                          :reviewer "Rina Reviewer"
                          :reason "Former contractor account is absent"
                          :scope "acme/source-repository"
                          :decision-id (request)}))
            closure-basis (:basis-t close-result)]
        (is (:ok? close-result))

        (is (:ok? (add-evidence! conn "F-001" "E-002"
                                 "acme/second-repository"
                                 "Later inventory shows another administrator grant")))
        (is (:ok?
             (service/reopen-finding!
              conn (merge (command-base)
                          {:finding-id "F-001"
                           :expected-status :finding.status/closed
                           :evidence-ids ["E-002"]
                           :reviewer "Rina Reviewer"
                           :reason "Access remains in a second repository"
                           :scope "acme/second-repository"
                           :decision-id (request)}))))

        (testing "the present changes without rewriting the closure view"
          (is (= :finding.status/reopened
                 (:finding/status (db/finding conn "F-001"))))
          (is (= :finding.status/closed
                 (:finding/status (db/finding-as-of conn "F-001" closure-basis)))))

        (testing "the closure decision retains evidence and reviewer"
          (let [closure (first (filter #(= :decision.type/close (:decision/type %))
                                       (db/decisions-for-finding conn "F-001")))]
            (is (= "Rina Reviewer" (:decision/reviewer closure)))
            (is (= ["E-001"] (mapv :evidence/id (:decision/evidence closure))))))

        (testing "history comes from Datomic assertions"
          (is (= [:finding.status/open :finding.status/closed :finding.status/reopened]
                 (->> (db/status-history conn "F-001")
                      (filter :datom/added?)
                      (mapv :finding/status)))))

        (testing "durable storage can be released and reopened"
          (local/release-db {:system (:datomic/system config)
                             :db-name (:datomic/db-name config)
                             :storage-dir (:datomic/storage-dir config)})
          (let [reopened-conn (db/connect-existing! config)]
            (is (= :finding.status/reopened
                   (:finding/status (db/finding reopened-conn "F-001"))))
            (is (= :finding.status/closed
                   (:finding/status
                    (db/finding-as-of reopened-conn "F-001" closure-basis)))))))
      (finally
        (local/release-db {:system (:datomic/system config)
                           :db-name (:datomic/db-name config)
                           :storage-dir (:datomic/storage-dir config)})))))

(deftest compare-and-swap-rejects-stale-close-test
  (let [config (assoc (test-config) :datomic/storage-dir :mem)
        conn (db/connect! config)]
    (create-finding! conn "F-CAS")
    (add-evidence! conn "F-CAS" "E-CAS" "one repository" "Account removed")
    (let [base {:finding-id "F-CAS"
                :expected-status :finding.status/open
                :evidence-ids ["E-CAS"]
                :reviewer "Rina Reviewer"
                :reason "Verified"
                :scope "one repository"
                :actor "local-reviewer"}
          first-tx (domain/close-tx
                    (assoc base :request-id (request) :decision-id (request)))
          stale-tx (domain/close-tx
                    (assoc base :request-id (request) :decision-id (request)))]
      (is (map? (db/transact! conn first-tx)))
      (is (thrown? Exception (db/transact! conn stale-tx))))))

(deftest duplicate-request-is-idempotently-rejected-test
  (let [config (assoc (test-config) :datomic/storage-dir :mem)
        conn (db/connect! config)
        request-id (request)
        command {:finding-id "F-DUP"
                 :title "Duplicate submission"
                 :asset "source-repository"
                 :severity :finding.severity/low
                 :actor "local-reviewer"
                 :request-id request-id}]
    (is (:ok? (service/create-finding! conn command)))
    (is (= "This request was already processed"
           (-> (service/create-finding! conn command) :errors first :message)))))
