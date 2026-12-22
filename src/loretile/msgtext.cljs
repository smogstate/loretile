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

(defn parse
  "`text` as hiccup children: a ``` block a `[:pre [:code …]]`, the rest
   inline. `opts`: :names — whose «@Name» is a mention chip, :me — the
   reader's own name (their chip stands out)."
  [text & [opts]]
  (let [parts (str/split (str text) #"```" -1)
        ;; an unclosed ``` is text
        closed (if (even? (count parts)) (concat (butlast (butlast parts)) [(str (last (butlast parts)) "```" (last parts))]) parts)]
    (vec (mapcat (fn [i part]
                   (if (odd? i)
                     [[:pre [:code (str/replace part #"^\n|\n$" "")]]]
                     (when (seq part) (inline part opts))))
                 (range) closed))))
