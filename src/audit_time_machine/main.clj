(ns audit-time-machine.main
  (:require [audit-time-machine.config :as config]
            [audit-time-machine.db :as db]
            [audit-time-machine.web :as web]
            [ring.adapter.jetty :as jetty])
  (:gen-class))

(defonce server (atom nil))

(defn start! []
  (let [config (config/load-config)
        conn (db/connect! config)
        instance (jetty/run-jetty
                  (web/app {:config config :conn conn})
                  {:host (:http/host config)
                   :port (:http/port config)
                   :join? false})]
    (reset! server instance)
    (println (str "Audit Time Machine running at http://"
                  (:http/host config) ":" (:http/port config) "/findings"))
    instance))

(defn stop! []
  (when-let [instance @server]
    (.stop instance)
    (reset! server nil)))

(defn -main [& _]
  (start!))
