(ns audit-time-machine.config
  (:require [clojure.edn :as edn]
            [clojure.java.io :as io])
  (:import [java.nio.file Paths]))

(defn- absolute-path [path]
  (let [candidate (Paths/get path (make-array String 0))]
    (str (if (.isAbsolute candidate)
           (.normalize candidate)
           (.normalize (.resolve (Paths/get (System/getProperty "user.dir")
                                            (make-array String 0))
                                candidate))))))

(defn load-config
  ([] (load-config "config.edn"))
  ([resource-name]
   (let [config (-> resource-name io/resource slurp edn/read-string)]
     (-> config
         (update :datomic/storage-dir absolute-path)
         (update :evidence/storage-dir absolute-path)))))
