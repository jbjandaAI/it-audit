(ns audit-time-machine.domain-test
  (:require [audit-time-machine.domain :as domain]
            [clojure.test :refer [deftest is testing]]))

(def valid-closure
  {:current-status :finding.status/open
   :evidence-ids ["E-001"]
   :reviewer "Rina Reviewer"
   :reason "Account removal is evidenced"
   :scope "acme/source-repository"})

(deftest closure-validation-test
  (testing "a complete open finding may close"
    (is (empty? (domain/closure-errors valid-closure))))

  (testing "a complete reopened finding may close"
    (is (empty? (domain/closure-errors
                 (assoc valid-closure :current-status :finding.status/reopened)))))

  (testing "each closure precondition produces a specific error"
    (let [errors (domain/closure-errors
                  (assoc valid-closure
                         :current-status :finding.status/closed
                         :evidence-ids []
                         :reviewer " "
                         :reason nil
                         :scope ""))]
      (is (= #{:finding/status :decision/evidence :decision/reviewer
               :decision/reason :decision/scope}
             (set (map :field errors))))))

  (testing "validation is a deterministic transformation"
    (is (= (domain/closure-errors (assoc valid-closure :unrelated "ignored"))
           (domain/closure-errors valid-closure)))))

(deftest reopen-validation-test
  (is (empty? (domain/reopen-errors
               (assoc valid-closure :current-status :finding.status/closed))))
  (is (= :finding/status
         (:field (first (domain/reopen-errors
                         (assoc valid-closure :current-status :finding.status/open)))))))

(deftest transaction-builder-test
  (let [command (assoc valid-closure
                       :finding-id "F-001"
                       :expected-status :finding.status/open
                       :actor "local-reviewer"
                       :request-id (random-uuid)
                       :decision-id (random-uuid))
        tx (domain/close-tx command)]
    (is (= :db/cas (ffirst tx)))
    (is (= :finding.status/closed (last (first tx))))
    (is (= :decision.type/close (:decision/type (second tx))))
    (is (= :command/close-finding (:tx/command (last tx))))))
