(ns audit-time-machine.evidence-test
  (:require [audit-time-machine.evidence :as evidence]
            [clojure.test :refer [deftest is testing]])
  (:import [java.nio.charset StandardCharsets]
           [java.nio.file Files]))

(deftest evidence-copy-and-hash-test
  (let [source (Files/createTempFile "audit-upload-" ".txt"
                                     (make-array java.nio.file.attribute.FileAttribute 0))
        directory (Files/createTempDirectory
                   "audit-evidence-"
                   (make-array java.nio.file.attribute.FileAttribute 0))
        bytes (.getBytes "audit" StandardCharsets/UTF_8)
        _ (Files/write source bytes (make-array java.nio.file.OpenOption 0))
        config {:evidence/storage-dir (str directory)
                :evidence/max-bytes 1024}
        stored (evidence/save-upload!
                config {:filename "proof.txt"
                        :content-type "text/plain"
                        :tempfile (.toFile source)})]
    (try
      (testing "the original name is not used as the storage name"
        (is (= "proof.txt" (:original-name stored)))
        (is (not= "proof.txt" (.getName (java.io.File. (:file-path stored))))))
      (testing "metadata describes the copied bytes"
        (is (= 5 (:byte-size stored)))
        (is (= "b81f37a043a6f767e7c94d105f4bd31282f3ecc20680bb9d09bd93461cf4c863"
               (:sha256 stored)))
        (is (some? (evidence/contained-file config (:file-path stored)))))
      (finally
        (evidence/delete-stored! stored)))))

(deftest unsafe-evidence-is-rejected-test
  (let [source (Files/createTempFile "audit-upload-" ".exe"
                                     (make-array java.nio.file.attribute.FileAttribute 0))
        config {:evidence/storage-dir (str (Files/createTempDirectory
                                            "audit-evidence-"
                                            (make-array java.nio.file.attribute.FileAttribute 0)))
                :evidence/max-bytes 1024}]
    (is (thrown-with-msg?
         clojure.lang.ExceptionInfo #"Unsupported file type"
         (evidence/save-upload! config {:filename "proof.exe"
                                        :content-type "application/octet-stream"
                                        :tempfile (.toFile source)})))
    (is (thrown-with-msg?
         clojure.lang.ExceptionInfo #"filename is unsafe"
         (evidence/save-upload! config {:filename "../proof.txt"
                                        :content-type "text/plain"
                                        :tempfile (.toFile source)})))
    (is (thrown-with-msg?
         clojure.lang.ExceptionInfo #"filename is unsafe"
         (evidence/save-upload! config {:filename "proof\"\r\nInjected.txt"
                                        :content-type "text/plain"
                                        :tempfile (.toFile source)})))))
