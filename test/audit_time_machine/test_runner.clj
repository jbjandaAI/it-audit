(ns audit-time-machine.test-runner
  (:require [audit-time-machine.domain-test]
            [audit-time-machine.evidence-test]
            [audit-time-machine.temporal-test]
            [audit-time-machine.web-test]
            [clojure.test :as test]))

(defn -main [& _]
  (let [result (test/run-tests 'audit-time-machine.domain-test
                               'audit-time-machine.evidence-test
                               'audit-time-machine.temporal-test
                               'audit-time-machine.web-test)]
    (System/exit (if (pos? (+ (:fail result) (:error result))) 1 0))))
