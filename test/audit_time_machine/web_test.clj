(ns audit-time-machine.web-test
  (:require [audit-time-machine.db :as db]
            [audit-time-machine.web :as web]
            [clojure.string :as str]
            [clojure.test :refer [deftest is testing]]
            [ring.util.codec :as codec])
  (:import [java.io ByteArrayInputStream]
           [java.nio.charset StandardCharsets]
           [java.util UUID]))

(defn test-system []
  (let [config {:datomic/system (str "web-test-" (UUID/randomUUID))
                :datomic/db-name "audit"
                :datomic/storage-dir :mem
                :evidence/storage-dir "./data/test-evidence"
                :evidence/max-bytes 5242880
                :demo/actor "web-test-reviewer"}]
    {:config config :conn (db/connect! config)}))

(defn request
  ([method uri] {:request-method method :uri uri :headers {}})
  ([method uri params]
   (let [encoded (codec/form-encode params)
         bytes (.getBytes encoded StandardCharsets/UTF_8)]
     {:request-method method
      :uri uri
      :headers {"content-type" "application/x-www-form-urlencoded"
                "content-length" (str (alength bytes))}
      :body (ByteArrayInputStream. bytes)})))

(defn uuid [] (str (UUID/randomUUID)))

(deftest browser-time-machine-flow-test
  (let [app (web/app (test-system))]
    (testing "the finding list renders"
      (let [response (app (request :get "/findings"))]
        (is (= 200 (:status response)))
        (is (str/includes? (:body response) "Audit Time Machine"))))

    (testing "the static new route wins over the finding-id route"
      (is (= 200 (:status (app (request :get "/findings/new"))))))

    (testing "create finding uses Post/Redirect/Get"
      (let [response (app (request :post "/findings/new"
                                   {"finding-id" "F-001"
                                    "title" "Former contractor access"
                                    "asset" "acme/source-repository"
                                    "severity" "high"
                                    "request-id" (uuid)}))]
        (is (= 303 (:status response)))
        (is (= "/findings/F-001" (get-in response [:headers "location"])))))

    (testing "record metadata-only remediation evidence"
      (let [response (app (request :post "/findings/F-001/evidence/new"
                                   {"evidence-id" "E-001"
                                    "note" "Account absent from access list"
                                    "scope" "acme/source-repository"
                                    "collected-at" "2026-07-18T10:00"
                                    "request-id" (uuid)}))]
        (is (= 303 (:status response)))))

    (let [close-response
          (app (request :post "/findings/F-001/close"
                        {"expected-status" "open"
                         "evidence-id" "E-001"
                         "reviewer" "Rina Reviewer"
                         "reason" "Account removal verified"
                         "scope" "acme/source-repository"
                         "request-id" (uuid)}))
          compare-uri (get-in close-response [:headers "location"])]
      (testing "closing redirects directly to a reproducible comparison"
        (is (= 303 (:status close-response)))
        (is (re-matches #"/findings/F-001/compare/\d+" compare-uri))
        (let [response (app (request :get compare-uri))]
          (is (= 200 (:status response)))
          (is (str/includes? (:body response) "As of closure"))))

      (app (request :post "/findings/F-001/evidence/new"
                    {"evidence-id" "E-002"
                     "note" "Access remains in a second repository"
                     "scope" "acme/second-repository"
                     "collected-at" "2026-07-18T11:00"
                     "request-id" (uuid)}))
      (let [reopen-response
            (app (request :post "/findings/F-001/reopen"
                          {"expected-status" "closed"
                           "evidence-id" "E-002"
                           "reviewer" "Rina Reviewer"
                           "reason" "Later scope expansion found access"
                           "scope" "acme/second-repository"
                           "request-id" (uuid)}))]
        (testing "reopening returns to the current finding"
          (is (= 303 (:status reopen-response))))

        (testing "the original comparison now shows closed history and reopened current state"
          (let [body (:body (app (request :get compare-uri)))]
            (is (str/includes? body "Reopened"))
            (is (str/includes? body "Closed"))))

        (testing "the history page is generated from Datomic history"
          (let [response (app (request :get "/findings/F-001/history"))]
            (is (= 200 (:status response)))
            (is (str/includes? (:body response) "Status facts from Datomic history"))))))))
