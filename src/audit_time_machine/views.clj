(ns audit-time-machine.views
  (:require [clojure.string :as str]
            [hiccup2.core :as h]))

(def css
  "body{font-family:system-ui,sans-serif;background:#f5f7f6;color:#173f33;margin:0}main,header{max-width:1050px;margin:auto;padding:1.3rem}header{display:flex;justify-content:space-between;align-items:center}a{color:#315f78}nav a,.button,button{display:inline-block;background:#285f4d;color:white;padding:.55rem .8rem;border:0;border-radius:.35rem;text-decoration:none;margin-right:.35rem;cursor:pointer}.secondary{background:#315f78}.danger{background:#88433b}.card{background:white;border:1px solid #cad6d0;border-radius:.55rem;padding:1rem;margin-bottom:1rem}.grid{display:grid;grid-template-columns:repeat(auto-fit,minmax(280px,1fr));gap:1rem}table{width:100%;border-collapse:collapse}th,td{text-align:left;padding:.65rem;border-bottom:1px solid #cad6d0;vertical-align:top}label{display:block;font-weight:650;margin-top:.8rem}input,textarea,select{box-sizing:border-box;width:100%;padding:.55rem;border:1px solid #9aaba3;border-radius:.3rem;font:inherit}input[type=checkbox]{width:auto}.errors{background:#fbefed;color:#88433b;padding:.8rem;border-radius:.4rem}.muted{color:#4e5e57}.status{font-weight:750}.basis{background:#fff7e4;padding:.6rem;border-radius:.35rem}.timeline li{margin-bottom:.7rem}.inline{display:inline}.narrow{max-width:700px}")

(defn label [value]
  (when value
    (-> value name (str/replace #"[-_]" " ") str/capitalize)))

(defn page [title & content]
  (str "<!doctype html>"
       (h/html
        [:html {:lang "en"}
         [:head
          [:meta {:charset "utf-8"}]
          [:meta {:name "viewport" :content "width=device-width,initial-scale=1"}]
          [:title title " · Audit Time Machine"]
          [:style css]]
         [:body
          [:header
           [:div [:h2 "Audit Time Machine"] [:div.muted "Clojure + Datomic Local"]]
           [:nav [:a {:href "/findings"} "Findings"]
            [:a {:href "/findings/new"} "Create finding"]]]
          (into [:main] content)]])))

(defn errors [items]
  (when (seq items)
    [:div.errors [:strong "Please fix:"]
     (into [:ul] (map (fn [{:keys [message]}] [:li message]) items))]))

(defn finding-table [findings]
  [:table
   [:thead [:tr [:th "ID"] [:th "Title"] [:th "Status"] [:th "Asset"] [:th]]]
   (into [:tbody]
         (map (fn [finding]
                [:tr
                 [:td (:finding/id finding)]
                 [:td (:finding/title finding)]
                 [:td.status (label (:finding/status finding))]
                 [:td (:finding/asset finding)]
                 [:td [:a {:href (str "/findings/" (:finding/id finding))} "Open"]]])
              findings))])

(defn findings-page [findings]
  (page "Findings"
        [:div.card [:h1 "Findings"]
         (if (seq findings)
           (finding-table findings)
           [:p "No findings yet. Create F-001 to begin the demonstration."])]))

(defn finding-form [values error-items]
  (page "Create finding"
        [:div.card.narrow [:h1 "Create finding"]
         (errors error-items)
         [:form {:method "post" :action "/findings/new"}
          [:input {:type "hidden" :name "request-id" :value (or (:request-id values) (random-uuid))}]
          [:label {:for "finding-id"} "Finding ID"]
          [:input#finding-id {:name "finding-id" :value (or (:finding-id values) "F-001") :required true}]
          [:label {:for "title"} "Title"]
          [:input#title {:name "title" :value (:title values) :required true}]
          [:label {:for "asset"} "Asset"]
          [:input#asset {:name "asset" :value (:asset values) :required true}]
          [:label {:for "severity"} "Severity"]
          [:select#severity {:name "severity"}
           (for [severity ["low" "medium" "high" "critical"]]
             [:option {:value severity :selected (= severity (:severity values))} (str/capitalize severity)])]
          [:p [:button {:type "submit"} "Create finding"]]]]))

(defn facts [finding]
  [:dl
   [:dt "Finding ID"] [:dd (:finding/id finding)]
   [:dt "Status"] [:dd.status (label (:finding/status finding))]
   [:dt "Asset"] [:dd (:finding/asset finding)]
   [:dt "Severity"] [:dd (label (:finding/severity finding))]])

(defn evidence-list [evidence]
  (if (seq evidence)
    (into [:ul]
          (map (fn [item]
                 [:li [:strong (:evidence/id item)] " — " (:evidence/note item)
                  [:div.muted "Scope: " (:evidence/scope item)
                   (when (:evidence/sha256 item) (str " · SHA-256 " (:evidence/sha256 item)))]
                  (when (:evidence/file-path item)
                    [:div [:a {:href (str "/evidence/" (:evidence/id item) "/download")}
                           "Download " (:evidence/original-name item)]])]))
          evidence)
    [:p.muted "No evidence has been recorded."]))

(defn decision-list [decisions]
  (if (seq decisions)
    (into [:ol.timeline]
          (map (fn [decision]
                 [:li
                  [:strong (label (:decision/type decision))] " by " (:decision/reviewer decision)
                  [:div (:decision/reason decision)]
                  [:div.muted "Scope: " (:decision/scope decision)
                   " · Transaction " (:transaction/basis-t decision)
                   " · " (str (:transaction/instant decision))]
                  (when (= :decision.type/close (:decision/type decision))
                    [:a {:href (str "/findings/"
                                    (:finding/id decision)
                                    "/compare/" (:transaction/basis-t decision))}
                     "Compare this closure"])]))
          decisions)
    [:p.muted "No close or reopen decisions yet."]))

(defn finding-page [finding evidence decisions historical-basis]
  (page (:finding/id finding)
        (when historical-basis
          [:p.basis "Showing facts as of transaction " historical-basis ". "
           [:a {:href (str "/findings/" (:finding/id finding))} "Return to current"]])
        [:div.card
         [:h1 (:finding/id finding) " · " (:finding/title finding)]
         (facts finding)
         (when-not historical-basis
           [:div
            [:a.button.secondary {:href (str "/findings/" (:finding/id finding) "/evidence/new")} "Add evidence"]
            (case (:finding/status finding)
              :finding.status/open [:a.button {:href (str "/findings/" (:finding/id finding) "/close")} "Close"]
              :finding.status/reopened [:a.button {:href (str "/findings/" (:finding/id finding) "/close")} "Close again"]
              :finding.status/closed [:a.button.danger {:href (str "/findings/" (:finding/id finding) "/reopen")} "Reopen"]
              nil)
            [:a.button.secondary {:href (str "/findings/" (:finding/id finding) "/history")} "Full history"]])]
        [:div.grid
         [:section.card [:h2 "Evidence"] (evidence-list evidence)]
         [:section.card [:h2 "Decisions"] (decision-list decisions)]]))

(defn evidence-form [finding values error-items]
  (page "Add evidence"
        [:div.card.narrow [:h1 "Add evidence to " (:finding/id finding)]
         (errors error-items)
         [:form {:method "post" :enctype "multipart/form-data"}
          [:input {:type "hidden" :name "request-id" :value (or (:request-id values) (random-uuid))}]
          [:label "Evidence ID"] [:input {:name "evidence-id" :value (or (:evidence-id values) "E-001") :required true}]
          [:label "Note"] [:textarea {:name "note" :required true} (:note values)]
          [:label "Scope"] [:input {:name "scope" :value (:scope values) :placeholder "Repository or asset covered" :required true}]
          [:label "Collected at"] [:input {:type "datetime-local" :name "collected-at" :value (:collected-at values) :required true}]
          [:label "Optional file (PDF, text, CSV, PNG, or JPEG; max 5 MB)"] [:input {:type "file" :name "file"}]
          [:p [:button {:type "submit"} "Record evidence"]]]]))

(defn decision-form [finding evidence action values error-items]
  (let [closing? (= action :close)]
    (page (if closing? "Close finding" "Reopen finding")
          [:div.card.narrow
           [:h1 (if closing? "Close " "Reopen ") (:finding/id finding)]
           (errors error-items)
           [:form {:method "post"}
            [:input {:type "hidden" :name "request-id" :value (or (:request-id values) (random-uuid))}]
            [:input {:type "hidden" :name "expected-status" :value (name (:finding/status finding))}]
            [:fieldset [:legend (if closing? "Supporting evidence" "Later evidence")]
             (if (seq evidence)
               (for [item evidence]
                 [:label [:input {:type "checkbox" :name "evidence-id" :value (:evidence/id item)}]
                  " " (:evidence/id item) " — " (:evidence/note item)])
               [:p.errors "Add evidence before recording this decision."])]
            [:label "Reviewer"] [:input {:name "reviewer" :value (:reviewer values) :required true}]
            [:label "Reason"] [:textarea {:name "reason" :required true} (:reason values)]
            [:label "Declared scope"] [:input {:name "scope" :value (:scope values) :required true}]
            [:p [:button {:type "submit" :class (when-not closing? "danger")}
                 (if closing? "Close finding" "Reopen finding")]]]])))

(defn compare-page [current historical basis decisions]
  (page "Compare finding"
        [:h1 "Current vs closure transaction " basis]
        [:div.grid
         [:section.card [:h2 "Current"] (facts current)]
         [:section.card [:h2 "As of closure"] (facts historical)]]
        [:section.card [:h2 "Why the answers differ"]
         [:p "The later transaction changed the current status. Datomic's as-of view retains the facts visible when the closure was recorded."]
         (decision-list decisions)]))

(defn history-page [finding statuses decisions]
  (page "Finding history"
        [:h1 "History · " (:finding/id finding)]
        [:section.card [:h2 "Status facts from Datomic history"]
         (into [:ol.timeline]
               (map (fn [row]
                      [:li [:strong (if (:datom/added? row) "Asserted " "Retracted ")]
                       (label (:finding/status row)) " · " (str (:transaction/instant row))
                       [:div.muted (label (:transaction/command row)) " by " (:transaction/actor row)]])
                    statuses))]
        [:section.card [:h2 "Explaining decisions"] (decision-list decisions)]))
