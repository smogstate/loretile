(ns loretile.person
  "The signed-in person's own Settings sections (Flow's E9, E10 —
   wiki/Sign-In.md § 3b): «Absence» — away from–to, a stand-in picked by
   name, who you stand in for — and «Channels» — your mail address (the
   IdP's the default) and the preferred channel. Both through `POST
   /api/people`; absent unless signed in (the endpoint is too)."
  (:require [clojure.string :as str]
            [promesa.core :as p]
            [reagent.core :as r]
            [loretile.i18n :as i18n :refer [t]]
            [loretile.store :as store]))

(defn- people!
  "POST `body` to api/people → a promise of the answer; a refusal rejects
   with the server's reason."
  [body]
  (-> (js/fetch "api/people" #js {:method "POST" :headers #js {"content-type" "application/edn"} :body (pr-str body)})
      (p/then (fn [^js r] (p/let [text (.text r)
                                  v (try (js->clj (js/JSON.parse text) :keywordize-keys true) (catch :default _ {:error text}))]
                            (if (.-ok r) v (p/rejected (ex-info (or (:error v) (str "HTTP " (.-status r))) {}))))))))

(defonce ^:private me (r/atom nil))   ; the answer of op me (and of every write)

(defn- load! [] (-> (people! {:op "me"}) (p/then #(reset! me %)) (p/catch (fn [_] nil))))

(defn- day "Epoch ms → yyyy-mm-dd, local." [ms]
  (let [d (js/Date. ms)] (str (.getFullYear d) "-" (.padStart (str (inc (.getMonth d))) 2 "0") "-" (.padStart (str (.getDate d)) 2 "0"))))
(defn- day-ms "yyyy-mm-dd → its local midnight, epoch ms." [s] (.getTime (js/Date. (str s "T00:00"))))
(defn- shown "Epoch ms → a local date." [ms] (.toLocaleDateString (js/Date. ms) (name @i18n/locale) #js {:dateStyle "medium"}))
;; an absence's `to` is the start of the day after its last day
(defn- last-day [to] (- to 86400000))

(defn- absence-section []
  (let [from (r/atom (day (js/Date.now))) to (r/atom nil) q (r/atom "") found (r/atom nil) pick (r/atom nil) err (r/atom nil)
        search! (fn [s] (reset! q s) (reset! pick nil)
                  (if (str/blank? s) (reset! found nil)
                      (-> (people! {:op "search" :q s}) (p/then #(when (= s @q) (reset! found (:people %)))) (p/catch (fn [_] nil)))))
        write! (fn [body] (reset! err nil)
                 (-> (people! body) (p/then #(do (reset! me %) (reset! pick nil) (reset! q "") (reset! found nil)))
                     (p/catch #(reset! err (ex-message %)))))]
    (fn []
      (let [{:keys [absence delegations-to-me]} @me
            f @from tt @to d @pick]
        [:section.absence
         [:h3 (t :ui/absence-heading)]
         [:p.muted (t :ui/absence-lead)]
         (when absence
           [:div.row.absence-current
            [:span (t :ui/absence-current {"{from}" (shown (:from absence)) "{to}" (shown (last-day (:to absence))) "{name}" (:delegate-name absence)})]
            [:button.absence-clear {:on-click #(write! {:op "absence-clear"})} (t :ui/absence-clear)]])
         [:div.row {:style {:align-items "center" :flex-wrap "wrap" :gap "8px"}}
          [:label (t :ui/absence-from) " " [:input.absence-from {:type "date" :value f :on-change #(reset! from (.. % -target -value))}]]
          [:label (t :ui/absence-to) " " [:input.absence-to {:type "date" :value (or tt "") :min f :on-change #(reset! to (.. % -target -value))}]]]
         [:div.row {:style {:align-items "center" :margin-top "8px"}}
          [:span.muted {:style {:min-width "100px"}} (t :ui/absence-delegate)]
          (if d
            [:span.absence-picked [:b (:name d)] " " [:button.icon-btn {:on-click #(reset! pick nil) :aria-label (t :ui/cancel)} "×"]]
            [:input.absence-search {:placeholder (t :ui/absence-search) :value @q :on-change #(search! (.. % -target -value))}])]
         (when (and (nil? d) (seq @found))
           [:ul.absence-found
            (for [x @found] ^{:key (:id x)} [:li [:button.absence-person {:data-id (:id x) :on-click #(reset! pick x)} (:name x)]])])
         ;; Save only once it can act: both days, the last not before the first, a stand-in
         (when (and d (seq f) (seq tt) (<= (day-ms f) (day-ms tt)))
           [:button.primary.absence-save
            {:on-click #(write! {:op "absence" :from (day-ms f) :to (+ (day-ms tt) 86400000) :delegate (:id d)})}
            (t :ui/save)])
         (when-let [e @err] [:p.conv-error {:role "alert"} (t :ui/people-refused {"{why}" e})])
         (for [{:keys [person name from to]} delegations-to-me]
           ^{:key person} [:p.absence-standing-in (t :ui/absence-standing-in {"{name}" name "{from}" (shown from) "{to}" (shown (last-day to))})])
         [:p.muted (t :ui/absence-one-hop)]]))))

(defn- channels-section []
  (let [mail (r/atom nil) pref (r/atom nil) err (r/atom nil) ok (r/atom false)]
    (fn []
      (let [{:keys [channels]} @me
            {:keys [links mail-set? idp-mail preferred]} channels
            m (if (some? @mail) @mail (if mail-set? (:mail links) ""))
            chosen (or @pref preferred "loretile")]
        [:section.channels
         [:h3 (t :ui/channels-heading)]
         [:div.row {:style {:align-items "center"}}
          [:span.muted {:style {:min-width "100px"}} (t :ui/channels-mail)]
          [:input.channels-mail {:type "email" :value m :placeholder (or idp-mail "")
                                 :on-change #(do (reset! ok false) (reset! mail (.. % -target -value)))}]]
         (when (seq idp-mail) [:p.muted (t :ui/channels-mail-hint {"{mail}" idp-mail})])
         [:div.row {:style {:align-items "center" :margin-top "8px"}}
          [:span.muted {:style {:min-width "100px"}} (t :ui/channels-preferred)]
          (for [[v k] [["loretile" :ui/channel-loretile] ["mail" :ui/channel-mail]]]
            ^{:key v} [:button {:class (str "channel-" v (when (= v chosen) " on")) :on-click #(do (reset! ok false) (reset! pref v))} (t k)])]
         [:button.primary.channels-save
          {:on-click #(do (reset! err nil)
                          (-> (people! {:op "channels-set" :links {:mail (str/trim m)} :preferred chosen})
                              (p/then (fn [v] (reset! me v) (reset! mail nil) (reset! pref nil) (reset! ok true)))
                              (p/catch (fn [e] (reset! err (ex-message e))))))}
          (t :ui/save)]
         (when @ok [:span.muted.channels-saved " " (t :ui/saved)])
         (when-let [e @err] [:p.conv-error {:role "alert"} (t :ui/people-refused {"{why}" e})])]))))

(defn settings-sections
  "«Absence» and «Channels» — only for a signed-in person, once the server answered."
  []
  (r/with-let [_ (when store/signed-in (load!))]
    (when (and store/signed-in @me)
      [:<> [absence-section] [channels-section]])))
