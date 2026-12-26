(ns loretile.watches
  "Watches (wiki/Views.md § Watches): the person watches a saved view or a
   competency question; when the nodes it shows change, the server tells them
   in a conversation (loretile.server.watches). This module lists this
   person's watches of the open graph and starts or stops one —
   `POST /api/graph/watches {graph op …}`."
  (:require [promesa.core :as p]
            [reagent.core :as r]
            [loretile.i18n :refer [t]]
            [loretile.identity :as identity]
            [loretile.notice :as notice]
            [loretile.store :as store]
            [loretile.sync :as sync]))

(defonce listed (r/atom {}))   ; gid → [watch …] of this person, as last listed

(defn- json [text] (js->clj (js/JSON.parse text) :keywordize-keys true))

(defn list!
  "This person's watches of graph `gid` (the open one). A promise of them."
  ([] (list! @store/current))
  ([gid] (-> (sync/graph-op "watches" {:graph gid :op "list" :owner (:id (identity/current))})
             (p/then #(let [ws (json %)] (swap! listed assoc gid ws) ws)))))

(defn of-graph
  "This person's watches of the open graph, as last listed (asked once when none are)."
  []
  (let [gid @store/current]
    (when (and gid (not (contains? @listed gid)))
      (swap! listed assoc gid [])
      (-> (list! gid) (p/catch (fn [_] (sync/ask-again! #(swap! listed dissoc gid))))))
    (get @listed gid)))

(defn watching
  "The watch among `ws` (`of-graph`, read ONCE at the top of a render — never
   inside a lazy `for`) of the view or question `ref` (`kind` \"view\" |
   \"question\"), or nil."
  [ws kind ref]
  (some #(when (and (= kind (:kind %)) (= ref (:ref %))) %) ws))

(defn watch!
  "Watch the view or question `ref`; `opts` {:report \"nodes\" | \"changes\" |
   \"count\", :line {:op :n}} (the server's `watches/reports`). A promise of the
   watch; rejected with the server's reason."
  [kind ref & [{:keys [report line]}]]
  (let [gid @store/current]
    (-> (sync/graph-op "watches" (cond-> {:graph gid :op "watch" :kind kind :ref ref :author (identity/current)}
                                   report (assoc :report report)
                                   line (assoc :line line)))
        (p/then (fn [text] (list! gid) (json text))))))

(defn unwatch! [w]
  (let [gid @store/current]
    (-> (sync/graph-op "watches" {:graph gid :op "unwatch" :id (:id w)}) (p/then #(list! gid)))))

(defn what-text
  "What watch `w` reports, in words."
  [{:keys [report line]}]
  (case report
    "changes" (t :ui/watch-report-changes)
    "count" (t :ui/watch-report-count-is {"{op}" (:op line) "{n}" (:n line)})
    (t :ui/watch-report-nodes)))

(defn choice
  "The watch of the view or question `ref` (`kind`): watched — what it reports
   and «Stop watching»; else «Watch», which opens what to report: nodes come
   and go, they change too, or their number crosses a line. `w` the watch
   (`watching`, read once by the caller); `said!` shows a line to the person."
  [kind ref w said!]
  (r/with-let [open (r/atom false) report (r/atom "nodes") op (r/atom ">") n (r/atom "5")]
    ;; every atom read ONCE here — never inside the lazy `for` below (it would not re-render)
    (let [fail #(notice/notice! {:kind :error :text (ex-message %)}) opened @open chosen @report]
      (cond
        w [:span.watch-choice
           [:span.muted.watch-what (what-text w)] " "
           [:button.link.view-watch.on {:on-click #(p/catch (unwatch! w) fail)} (t :ui/unwatch)]]
        (not opened) [:button.link.view-watch {:on-click #(reset! open true)} (t :ui/watch)]
        :else
        [:span.watch-choice.watch-form
         (for [[v k] [["nodes" :ui/watch-report-nodes] ["changes" :ui/watch-report-changes] ["count" :ui/watch-report-count]]]
           ^{:key v} [:label.check [:input {:type "radio" :name (str "watch-" ref) :value v :checked (= v chosen)
                                            :class (str "watch-report-" v) :on-change #(reset! report v)}] " " (t k)])
         (when (= "count" chosen)
           [:span.watch-line
            [:select.watch-op {:value @op :on-change #(reset! op (.. % -target -value))}
             (for [o [">" ">=" "<" "<="]] ^{:key o} [:option {:value o} o])]
            [:input.watch-n {:type "number" :min 0 :value @n :on-change #(reset! n (.. % -target -value))}]])
         [:span.row
          [:button.primary.watch-start
           {:on-click #(-> (watch! kind ref (cond-> {:report @report}
                                              (= "count" @report) (assoc :line {:op @op :n (js/parseFloat @n)})))
                           (p/then (fn [_] (reset! open false) (said! (t :ui/watch-started))))
                           (p/catch fail))}
           (t :ui/watch)]
          [:button.link {:on-click #(reset! open false)} (t :ui/cancel)]]]))))
