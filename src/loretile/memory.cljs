(ns loretile.memory
  "TOPIC MEMORY in a sitting (wiki/Harness.md § 3.5): at a sitting's
   first typed turn on a graph — and again, at most `asks-max` times in
   all, when a later turn turns to a NEW TOPIC (`again?`) — what the
   person's KEPT sessions remember — on this graph, or found by the words
   and meaning of what they asked (server/…/session_memory.clj, the
   person's own sessions only, checked against their graphs: what no longer
   holds dropped and counted, what changed «may be out of date» with its
   current value) — becomes a `:memory` message of the sitting: listed as
   «Used memory», each item with a way to drop it, and read by the model as
   context (context/memory-text). Kept with the sitting like any message;
   and the view of a structured FOLD (handles/fold-of)."
  (:require [clojure.string :as str]
            [promesa.core :as p]
            [loretile.context :as context]
            [loretile.i18n :refer [t] :as i18n]))

(def wait-ms "How long a turn waits for memory; past it, the turn goes without." 2000)
(def asks-max "Memory fetches a sitting makes, at most: its first typed turn, then turns on a new topic." 3)

(defn needed?
  "A sitting (`msgs`) on graph `home` asks for memory at its first typed turn."
  [msgs home]
  (and home (not-any? #(#{:user :memory} (:who %)) msgs)))

(defn- asks [msgs] (filter #(= :memory (:who %)) msgs))

(defn- stems
  "A text's words as the topic rule compares them: lower case, «ё» as «е»,
   words of 4 letters or more, each its first 5 (a crude stem: «заёмщиков»
   and «заёмщика» are one)."
  [s]
  (set (for [w (str/split (str/replace (str/lower-case (str s)) "ё" "е") #"[^a-z0-9а-яäöüß]+")
             :when (>= (count w) 4)]
         (subs w 0 (min 5 (count w))))))

(defn again?
  "Does a LATER turn (`text`, `mentions` [{:id}]) of a sitting that asked
   for memory already turn to a NEW TOPIC, and may it ask again (fewer than
   `asks-max` asks so far)? A new topic: an @mention of a node no earlier ask
   named nor an offered item is about — or, THE WORDS RULE, a turn of 2+
   words (4+ letters) of which fewer than a quarter are in the earlier asks'
   words or the offered items' texts."
  [msgs home text mentions]
  (let [ms (asks msgs)]
    (boolean
     (and home (seq ms) (< (count ms) asks-max)
          (or (let [covered (set (concat (mapcat :nodes ms) (keep :node (mapcat :items ms))))]
                (some #(not (covered (:id %))) mentions))
              (let [ws (stems text)
                    seen (stems (str/join " " (concat (map :query ms) (map :text (mapcat :items ms)))))]
                (and (>= (count ws) 2) (< (* 4 (count (filter seen ws))) (count ws)))))))))

(defn fetch!
  "Promise of the `:memory` message for graph `home` and the words `text`
   (and the @mentioned nodes' titles) through `session!` (chat's POST
   api/session) — only the items no earlier ask of the sitting (`msgs`)
   offered; it records the ask (`:query`, `:nodes`) even when it brings
   nothing new (then nothing is shown). nil when the server did not answer
   within `wait-ms` (a sitting never waits long on memory, nor on its failure)."
  [session! home text mentions msgs]
  (let [q (str/join " " (cons (str text) (keep :title mentions)))
        offered (set (map context/memory-key (mapcat :items (asks msgs))))
        first? (empty? (asks msgs))]
    (-> (session! {:op "memory" :graph home :query (subs q 0 (min 500 (count q)))})
        (p/timeout wait-ms)
        (p/then (fn [{:keys [memory gone]}]
                  (let [new (vec (remove #(offered (context/memory-key %)) memory))]
                    (cond-> {:who :memory :graph home :at (js/Date.now) :items new :query q :nodes (vec (keep :id mentions))}
                      ;; how many no longer hold: said with what is new, or at the first ask
                      (and (pos? (or gone 0)) (or first? (seq new))) (assoc :gone gone)))))
        (p/catch (fn [_] nil)))))

(defn- day [at] (let [d (js/Date. at)] (if (js/isNaN (.getTime d)) "" (.toLocaleDateString d (name @i18n/locale) #js {:day "numeric" :month "short"}))))

(defn from-text "«— from your session «…» of <day>»" [{:keys [title at]}] (t :chat/memory-from {"{title}" title "{day}" (day at)}))

(defn used-view
  "The sitting's «Used memory»: each item, its session and day — one whose
   source changed since «may be out of date», with its current value —
   «Don't use» (`drop!` with its key, [session ref] — refs repeat across
   sessions), dropped ones struck through, no longer read; and how many no
   longer hold. Nothing for an ask that brought nothing."
  [{:keys [items dropped gone]} drop!]
  (let [off (set dropped) gone (or gone 0)]
    (when (or (seq items) (pos? gone))
      [:details.msg.msg-memory.muted {:open true}
       [:summary (t :chat/memory-used {"{n}" (count (remove #(off (context/memory-key %)) items))})
        (when (pos? gone) [:span.memory-gone " · " (t :chat/memory-gone {"{n}" gone})])]
       [:ul.memory-items
        (for [{:keys [kind text now] :as x} items :let [k (context/memory-key x) off? (off k)]]
          ^{:key (pr-str k)}
          [:li {:class (when off? "memory-dropped")}
           [:span.memory-kind (i18n/enum-label "memory-kind" (keyword kind))] " "
           [:span.memory-text text] " "
           (when now [:span.memory-stale (t :chat/memory-stale {"{now}" now}) " "])
           [:span.memory-from (from-text x)]
           (when-not off?
             [:button.memory-drop {:on-click #(drop! k) :aria-label (str (t :chat/memory-drop) ": " text)} (t :chat/memory-drop)])])]])))

(defn fold-view
  "A structured fold, opened: its gist, then what it kept under each heading."
  [{:keys [replaced before after]} {:keys [gist] :as f}]
  [:div.ctx-summary-text.fold
   (when-not (str/blank? gist) [:p.fold-gist gist])
   (for [k [:facts :decisions :open :handles] :let [xs (get f k)] :when (seq xs)]
     ^{:key k} [:div.fold-part [:b (i18n/enum-label "fold" k)] [:ul (for [[i x] (map-indexed vector xs)] ^{:key i} [:li x])]])
   (when (and before after)
     [:p.fold-size (t :chat/fold-size {"{n}" (count replaced) "{before}" before "{after}" after})])])
