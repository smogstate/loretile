(ns loretile.context
  "The assistant's conversation as the model reads it, OpenCode-style: a
   SUMMARY of what was compacted plus the RECENT messages of the sitting,
   as prior turns. Pure: the chat hands it the sitting's messages and how
   each card was decided.

   A message the chat keeps ({:who :text …}) reads as:
     :user / :act   → a user turn (its `:said` where the model read more)
     :llm           → an assistant turn, plus one line per card it proposed
                      with its outcome (accepted / rejected / pending)
     :trace         → «[tool → short result]», the result only for the last
                      `tool-recent` messages (older ones pruned to the name)
     :summary       → the summary of everything before it (the latest one)
     :sys           → not read (notes, errors)
   Messages marked `:compacted` were folded into a summary and are not read."
  (:require [clojure.string :as str]
            [loretile.llm :as llm]))

(def keep-recent "messages kept verbatim at a compaction" 6)
(def doc-recent "messages a document's part carries beside the summary" 4)
(def tool-recent "messages whose tool results are still shown" 6)
(def summary-chars "the summary at most" 6000)

(defn clip [s n] (let [s (str s)] (if (> (count s) n) (str (subs s 0 n) "…") s)))

(def ^:private outcome-words
  ;; i18n-ignore
  {:accepted "принята" :rejected "отклонена" :pending "ждёт решения" :decided "решена"})

(defn card-key [{:keys [card data]}] [card (:id data) (:from data) (:to data)])

(defn card-line
  "One line naming a proposal card, for the model."
  [{:keys [card data]}]
  (str (name card) " "
       (if (:from data)
         (str (:from data) " —" (some-> (:type data) name) "→ " (:to data))
         (str (or (:title data) (:question data) (:label data) "") " [" (:id data) "]"))))

(defn card-ref [c] {:k (card-key c) :line (card-line c)})

(defn live
  "The messages a turn reads: those after the last compaction."
  [msgs]
  (vec (remove :compacted msgs)))

(defn summary [msgs] (:text (last (filter #(= :summary (:who %)) (live msgs)))))

(defn- entry
  "A message → [role text], or nil when the model does not read it."
  [m outcome tools?]
  (case (:who m)
    (:user :act) [:user (or (:said m) (:text m))]
    :llm [:assistant (str (:text m)
                          (when-let [cs (seq (:cards m))]
                            ;; i18n-ignore
                            (str "\n[карточки: " (str/join "; " (for [{:keys [k line]} cs]
                                                                   (str line " — " (outcome-words (outcome k) "решена"))))
                                 "]")))]
    :trace [:assistant (str "[" (or (:call m) (:text m))
                            (when (and tools? (:result m)) (str " → " (:result m))) "]")]
    nil))

(defn entries
  "The live messages after the summary as [role text], tool results pruned
   from all but the last `tool-recent` messages."
  [msgs outcome]
  (let [ms (live msgs)
        ms (if-let [i (last (keep-indexed #(when (= :summary (:who %2)) %1) ms))] (subvec ms (inc i)) ms)
        n (count ms)]
    (vec (keep-indexed (fn [i m] (when-let [[r tx] (entry m outcome (>= i (- n tool-recent)))]
                                   (when-not (str/blank? tx) [r tx])))
                       ms))))

(defn- turns-of [summary es]
  (let [ts (llm/joined (for [[r tx] es] {:role r :text tx}))
        head (cond-> []
               ;; i18n-ignore
               summary (conj {:role :user :text (str "Краткое содержание предыдущей части разговора:\n" summary)})
               ;; a provider wants the user first (the interview opens with the assistant)
               ;; i18n-ignore
               (and (nil? summary) (= :assistant (:role (first ts)))) (conj {:role :user :text "(начало разговора)"}))]
    (llm/joined (into head ts))))

(defn tokens [turns] (apply llm/estimate (map :text turns)))

(defn history
  "The prior turns the next turn carries: the summary, then the recent
   messages — `recent` of them at most (a document's part), and never past
   `budget` tokens: the oldest are left out first."
  [msgs {:keys [outcome recent budget]}]
  (let [s (summary msgs)
        es (cond->> (entries msgs (or outcome (constantly nil))) recent (take-last recent))]
    (loop [es (vec es)]
      (let [ts (turns-of s es)]
        (if (and budget (> (tokens ts) budget) (> (count es) 1))
          (recur (subvec es 1))
          ts)))))

(defn transcript
  "What a compaction reads: the old summary, then the messages, tool
   results pruned (names only) and each message clipped."
  [msgs outcome]
  (str (when-let [s (summary msgs)]
         ;; i18n-ignore
         (str "ПРЕЖНЕЕ КРАТКОЕ СОДЕРЖАНИЕ:\n" s "\n\n"))
       ;; i18n-ignore
       "РАЗГОВОР:\n"
       (str/join "\n" (for [m (live msgs) :let [[r tx] (entry m (or outcome (constantly nil)) false)] :when tx]
                        (str (if (= :user r) "user: " "assistant: ") (clip tx 3000))))))

(def compact-system
  (str
   ;; i18n-ignore
   "Ты сжимаешь разговор ассистента графа знаний с пользователем, чтобы продолжить его без потери нити."
   ;; i18n-ignore
   " Напиши краткое содержание для продолжения разговора: цель пользователя; что решено; что сделано"
   ;; i18n-ignore
   " (какие узлы, типы, связи предложены, приняты или отклонены — с их id); открытые вопросы и что осталось сделать."
   ;; i18n-ignore
   " Если есть прежнее краткое содержание — включи его суть. Пиши сжато, списками, не длиннее 300 слов, на языке разговора."
   ;; i18n-ignore
   " Ответ — только текст краткого содержания, без JSON и вступлений."))

(defn split-at-recent
  "The index of the first message kept verbatim when `msgs` is compacted:
   every live message before it is folded into the summary. The last
   `keep-recent` conversation messages are kept — fewer (two at least) when
   they alone pass `limit` tokens, or every compaction would find the tail
   over the threshold again. nil when there is nothing to fold."
  [msgs limit]
  (let [idx (vec (keep-indexed (fn [i m] (when (and (not (:compacted m)) (#{:user :llm :act} (:who m))) i)) msgs))
        n (count idx)
        size #(apply llm/estimate (map :text (subvec msgs (idx (- n %)))))
        k (loop [k (min keep-recent n)] (if (and (> k 2) (> (size k) limit)) (recur (dec k)) k))]
    (when (> n k) (idx (- n k)))))

(defn folded
  "`msgs` with every live message before `cut` marked :compacted and the
   summary message `s` placed at `cut`."
  [msgs cut s]
  (vec (concat (map #(assoc % :compacted true) (subvec msgs 0 cut))
               [s]
               (subvec msgs cut))))
