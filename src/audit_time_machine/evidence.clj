(ns audit-time-machine.evidence
  (:require [clojure.java.io :as io]
            [clojure.string :as str])
  (:import [java.io File FileInputStream FileOutputStream]
           [java.nio.file Files LinkOption Path Paths]
           [java.security DigestInputStream MessageDigest]
           [java.util UUID]))

(def allowed-media-types
  #{"text/plain" "text/csv" "application/csv" "application/pdf"
    "image/png" "image/jpeg"})

(defn upload-present? [upload]
  (and upload (not (str/blank? (:filename upload)))))

(defn- safe-display-name? [filename]
  (and (not (str/blank? filename))
       (= filename (.getName (io/file filename)))
       (not (contains? #{"." ".."} filename))
       (not (str/includes? filename "\\"))
       (not (re-find #"[\x00-\x1f\x7f\"]" filename))))

(defn- upload-file [upload]
  (let [tempfile (:tempfile upload)]
    (cond
      (instance? File tempfile) tempfile
      (instance? Path tempfile) (.toFile ^Path tempfile)
      :else nil)))

(defn- hex [bytes]
  (apply str (map #(format "%02x" (bit-and 0xff %)) bytes)))

(defn save-upload!
  [{:evidence/keys [storage-dir max-bytes]} upload]
  (when (upload-present? upload)
    (let [filename (:filename upload)
          media-type (or (:content-type upload) "application/octet-stream")
          source (upload-file upload)
          size (when source (.length ^File source))]
      (cond
        (not (safe-display-name? filename))
        (throw (ex-info "The submitted filename is unsafe" {:field :evidence/file}))

        (nil? source)
        (throw (ex-info "The upload has no readable temporary file" {:field :evidence/file}))

        (Files/isSymbolicLink (.toPath ^File source))
        (throw (ex-info "Symbolic-link uploads are not accepted" {:field :evidence/file}))

        (> size max-bytes)
        (throw (ex-info (str "The file exceeds the " max-bytes " byte limit")
                        {:field :evidence/file}))

        (not (contains? allowed-media-types media-type))
        (throw (ex-info (str "Unsupported file type: " media-type)
                        {:field :evidence/file}))

        :else
        (let [directory (Paths/get storage-dir (make-array String 0))
              _ (Files/createDirectories directory
                                         (make-array java.nio.file.attribute.FileAttribute 0))
              target (.normalize (.resolve directory (str (UUID/randomUUID))))
              digest (MessageDigest/getInstance "SHA-256")]
          (when-not (.startsWith target (.normalize (.toAbsolutePath directory)))
            (throw (ex-info "Evidence path escaped its storage directory" {})))
          (with-open [input (DigestInputStream. (FileInputStream. source) digest)
                      output (FileOutputStream. (.toFile target))]
            (io/copy input output)
            (.sync (.getFD output)))
          {:file-path (str target)
           :original-name filename
           :media-type media-type
           :byte-size size
           :sha256 (hex (.digest digest))})))))

(defn delete-stored! [{:keys [file-path]}]
  (when file-path
    (Files/deleteIfExists (Paths/get file-path (make-array String 0)))))

(defn contained-file
  [{:evidence/keys [storage-dir]} file-path]
  (when file-path
    (let [directory (.normalize (.toAbsolutePath
                                 (Paths/get storage-dir (make-array String 0))))
          candidate (.normalize (.toAbsolutePath
                                 (Paths/get file-path (make-array String 0))))]
      (when (and (.startsWith candidate directory)
                 (Files/isRegularFile candidate (make-array LinkOption 0))
                 (not (Files/isSymbolicLink candidate)))
        (.toFile candidate)))))
