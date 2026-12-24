(ns loretile.msgtext
  "A conversation message's text as hiccup, messenger-style (wiki/Code.md
   § Conversations): `*bold*` / `**bold**`, `_italic_`, `~strike~`, `code`,
   ``` blocks ```, http(s) links, line breaks, «@Name» of a mentioned person
   as a chip. Text only ever becomes strings in hiccup — never HTML — so a
   «<script>» someone wrote shows as what they wrote."
  (:require [clojure.string :as str]))

(defn- esc [s] (str/replace s #"[.*+?^${}()|\[\]\\]" "\\$&"))

(defn- inline-re
  "One pattern for every inline mark; the groups: 1 code, 2 a link, 3 a
   mention, 4 **bold**, 5 *bold*, 6 _italic_, 7 ~strike~. `names` the
   people a mention may name (the longest first: «@Ann Lee» before «@Ann»)."
  [names]
  (js/RegExp.
   (str "`([^`\\n]+)`"
        ;; a link ends before the punctuation that closes a sentence or a bracket
        "|(https?://[^\\s<>\"]*[^\\s<>\".,;:!?)\\]'»])"
        "|@(" (if (seq names) (str/join "|" (map esc (sort-by count > names))) "(?!x)x") ")"
        "|\\*\\*([^\\n]+?)\\*\\*"
        "|\\*([^*\\s](?:[^*\\n]*[^*\\s])?)\\*"
        ;; not inside a word: snake_case stays as typed
        "|(?<![\\p{L}\\p{N}_])_([^_\\n]+)_(?![\\p{L}\\p{N}_])"
        "|~([^~\\n]+)~")
   "gu"))

(defn- lines
  "Plain text with its line breaks kept."
  [s]
  (remove #{""} (interpose [:br] (str/split s #"\n" -1))))

(defn- inline [s opts]
  (let [re (inline-re (:names opts))]
    (loop [from 0 out []]
      (set! (.-lastIndex re) from)
      (if-let [m (.exec re s)]
        (let [at (.-index m)
              g #(aget m %)
              piece (cond
                      (g 1) [:code (g 1)]
                      (g 2) [:a {:href (g 2) :target "_blank" :rel "noopener noreferrer"} (g 2)]
                      (g 3) [:span.conv-at {:class (when (= (g 3) (:me opts)) "me")} (str "@" (g 3))]
                      (g 4) (into [:strong] (inline (g 4) opts))
                      (g 5) (into [:strong] (inline (g 5) opts))
                      (g 6) (into [:em] (inline (g 6) opts))
                      (g 7) (into [:s] (inline (g 7) opts)))]
          (recur (+ at (count (g 0))) (-> out (into (lines (subs s from at))) (conj piece))))
        (into out (lines (subs s from)))))))

(defn- cells [line]
  (mapv str/trim (str/split (str/replace (str/trim line) #"^\||\|$" "") #"\|" -1)))

;; a block's look travels with it (the chat and a conversation alike; no stylesheet of its own)
(def ^:private cell-style {:border "1px solid var(--line)" :padding "4px 8px" :text-align "left" :vertical-align "top" :min-width "5em"})

(def ^:private table-rule #"^\s*\|?\s*:?-{2,}:?\s*(\|\s*:?-{2,}:?\s*)*\|?\s*$")
(def ^:private bullet #"^\s*[-*•]\s+(.*)$")
(def ^:private numbered #"^\s*\d+[.)]\s+(.*)$")

(defn- blocks
  "A model's Markdown, the few blocks an answer uses (public issues #8, #21):
   «# heading», «- item» / «1. item» lists and | tables | (a header row, a
   rule row, then rows) — a table scrolls sideways in a narrow panel.
   Everything else is lines of inline text."
  [s opts]
  (loop [ls (str/split s #"\n" -1) out [] para []]
    (let [flush (fn [out] (if (seq para) (into out (inline (str/replace (str/join "\n" para) #"\n+$" "") opts)) out))
          [l nxt] ls]
      (cond
        (empty? ls) (flush out)
        (and (str/starts-with? (str/trim l) "|") nxt (re-matches table-rule nxt))
        (let [rows (take-while #(str/starts-with? (str/trim %) "|") (drop 2 ls))
              cell (fn [tag c] (into [tag {:style cell-style}] (inline c opts)))]
          (recur (drop (+ 2 (count rows)) ls)
                 (conj (flush out)
                       [:div.md-table {:style {:overflow-x "auto" :max-width "100%" :margin "6px 0"}}
                        [:table {:style {:border-collapse "collapse" :font-size "13px"}}
                                       [:thead (into [:tr] (map #(cell :th %) (cells l)))]
                                       (into [:tbody] (map (fn [r] (into [:tr] (map #(cell :td %) (cells r)))) rows))]])
                 []))
        (re-matches #"^\s*#{1,6}\s+.*" l)
        (recur (rest ls) (conj (flush out) (into [:div.md-h {:style {:font-weight 600 :margin "6px 0 2px"}}] (inline (str/replace l #"^\s*#+\s+|\s+#+\s*$" "") opts))) [])
        (or (re-matches bullet l) (re-matches numbered l))
        (let [re (if (re-matches bullet l) bullet numbered)
              items (take-while #(re-matches re %) ls)]
          (recur (drop (count items) ls)
                 (conj (flush out) (into [(if (= re bullet) :ul :ol) {:style {:margin "4px 0" :padding-left "20px"}}]
                                         (map #(into [:li] (inline (second (re-matches re %)) opts)) items)))
                 []))
        ;; a blank line between blocks is no line of its own
        (and (str/blank? l) (empty? para)) (recur (rest ls) out [])
        :else (recur (rest ls) out (conj para l))))))

(defn parse
  "`text` as hiccup children: a ``` block a `[:pre [:code …]]`, the rest
   inline. `opts`: :names — whose «@Name» is a mention chip, :me — the
   reader's own name (their chip stands out), :blocks — headings, lists and
   tables too (an assistant's answer)."
  [text & [opts]]
  (let [parts (str/split (str text) #"```" -1)
        ;; an unclosed ``` is text
        closed (if (even? (count parts)) (concat (butlast (butlast parts)) [(str (last (butlast parts)) "```" (last parts))]) parts)]
    (vec (mapcat (fn [i part]
                   (if (odd? i)
                     [[:pre [:code (str/replace part #"^\n|\n$" "")]]]
                     (when (seq part) (if (:blocks opts) (blocks part opts) (inline part opts)))))
                 (range) closed))))
