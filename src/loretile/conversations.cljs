(ns loretile.conversations
  "Conversations (2026-12-16, wiki/Code.md § Conversations): people talk
   about an entity of a graph — a node, a link, the graph itself (material, a
   test question and a saved view take them too) — open or resolved, its
   messages one after another. They live on the server beside the graph
   (`POST /api/graph/conversations`), never in its events. Who writes is
   `loretile.identity`; a person with no name yet is asked for it inline,
   once, before their first message. «@» in a composer mentions a person
   known in the graph. What this browser has read is remembered here
   (localStorage `loretile-conv-seen`): a conversation with messages after
   that is NEW.

   Shown on its entity: `section` (a node's popup, a link's panel, the
   graph's page); the person's own list is `page` (#/conversations).

   THE ASSISTANT answers only when asked — «Ask the assistant», or
   «@assistant» (ru «@ассистент», de «@assistent») in a message: it reads the
   conversation and what it is on and answers as a message by «Assistant»,
   the changes it proposes as cards under it (stored with the message, so
   colleagues see them); whoever accepts one writes it as themself, the
   guard judging, and the conversation notes it. The model call and the
   writes are `loretile.chat`'s (`assistant`, set by it); it never resolves."
  (:require [clojure.string :as str]
            [promesa.core :as p]
            [reagent.core :as r]
            [loretile.i18n :as i18n :refer [t]]
            [loretile.icons :as icons]
            [loretile.identity :as identity]
            [loretile.llm :as llm]
            [loretile.profile :as profile]
            [loretile.store :as store]
            [loretile.sync :as sync]))

(defn- json [text] (js->clj (js/JSON.parse text) :keywordize-keys true))

;; --- the server -----------------------------------------------------------------------

(defonce lists (r/atom {}))     ; gid → {:conversations [...] :counts {:open :resolved}} — every one of the graph
(defonce ^:private people (r/atom {}))   ; gid → [{:id :name}]
(defonce ^:private asking (atom #{}))
(defonce opened (r/atom #{}))   ; conversations open as a chat
(defonce mine (r/atom nil))     ; the person's own, across graphs: [conversation …] (mine ∪ mentioned)

(defn- call! [gid body] (p/then (sync/graph-op "conversations" (assoc body :graph gid)) json))

(defn- across!
  "POST api/conversations: the conversations of every graph, filtered."
  [body]
  (-> (js/fetch "api/conversations" #js {:method "POST" :headers #js {"content-type" "application/edn"} :body (pr-str body)})
      (p/then (fn [^js r] (if (.-ok r) (.text r) (p/rejected (ex-info (str "HTTP " (.-status r)) {:status (.-status r)})))))
      (p/then json)))

(defn refresh!
  "Graph `gid`'s conversations (the open graph's) asked again. A promise."
  [& [gid]]
  (when-let [gid (or gid @store/current)]
    (-> (call! gid {:op "list"})
        (p/then #(swap! lists assoc gid %))
        (p/catch (fn [_] nil)))))

(defn of-graph
  "Graph `gid`'s conversations (the open graph's) as last asked — asked once
   when never yet; nil before the first answer."
  [& [gid]]
  (let [gid (or gid @store/current)
        l (get @lists gid)]
    (when (and gid (nil? l) (not (@asking gid)))
      (swap! asking conj gid)
      (p/finally (refresh! gid) #(swap! asking disj gid)))
    l))

(defn search!
  "What graph `gid`'s conversations say about `query` — the server's index,
   words and meaning, best first, each with its :match. A promise of the list."
  [gid query & [limit]]
  (p/then (call! gid {:op "search" :query query :limit (or limit 20)}) :conversations))

(defonce opener (atom nil))   ; ui's: (fn [conversation]) — onto its entity (a link's panel is ui's)

(declare seen!)

(defn go!
  "Conversation `c` open on its entity (its graph's deep link): from the
   page, the palette, an answer's chip."
  [c]
  (swap! opened conj (:id c))
  (seen! c)
  (when-let [f @opener] (f c)))

(defn go-id!
  "Conversation `id` of graph `gid` (an answer names it) open on its entity."
  [gid id]
  (-> (call! gid {:op "get" :id id}) (p/then go!) (p/catch (fn [_] nil))))

(defn refresh-mine!
  "The person's own conversations across graphs — those they wrote in and
   those they are @mentioned in. A promise."
  []
  (let [me (:id (identity/current))]
    (-> (p/all [(across! {:mine me}) (across! {:mentioned me})])
        (p/then (fn [[a b]] (reset! mine (vec (vals (into {} (map (juxt :id identity)) (concat (:conversations a) (:conversations b))))))))
        (p/catch (fn [_] nil)))))

(defn- people-of [gid]
  (let [ps (get @people gid)]
    (when (nil? ps)
      (swap! people assoc gid [])
      (-> (call! gid {:op "people"}) (p/then #(swap! people assoc gid (vec %))) (p/catch (fn [_] nil))))
    ps))

;; --- read, new ------------------------------------------------------------------------

(def ^:private seen-key "loretile-conv-seen")
(defonce ^:private seen (r/atom (try (js->clj (js/JSON.parse (or (.getItem js/localStorage seen-key) "{}"))) (catch :default _ {}))))

(defn new?
  "Has conversation `c` messages this browser has not shown, the last of them
   someone else's?"
  [{:keys [id messages]}]
  (and (> (count messages) (get @seen id 0))
       (not= (:id (identity/current)) (:author (peek messages)))))

(defn- seen! [{:keys [id messages]}]
  (when (> (count messages) (get @seen id 0))
    (swap! seen assoc id (count messages))
    (store/write! seen-key (js/JSON.stringify (clj->js @seen)))))

(defn unread
  "How many of the person's own conversations (`mine`) have new messages."
  []
  (count (filter new? @mine)))

;; --- writes -----------------------------------------------------------------------------

(defonce assistant (atom nil))   ; loretile.chat's hands: {:answer! (fn [gid c] → {:text :cards}) :apply! (fn [card] → {:change}|{:error})}
(defonce thinking (r/atom #{}))  ; conversations the assistant is answering now
(defonce ^:private ai-errors (r/atom {}))   ; conversation id → why its answer did not come (this browser)

;; i18n-ignore — the names it answers to in every language
(def ^:private ai-re #"(?i)(?:^|\s)@(?:assistant|ассистент|assistent)(?=$|[\s.,!?:;)])")

(defn calls-ai?
  "Does `text` ask the assistant in, by any of its names (`ai-re`: en, ru, de)?"
  [text]
  (boolean (re-find ai-re (str text))))

(defn- wrote! [gid c]
  (swap! lists update-in [gid :conversations] (fn [cs] (conj (vec (remove #(= (:id c) (:id %)) cs)) c)))
  (seen! c)
  (refresh! gid)
  (refresh-mine!)
  c)

(declare ask!)

(defn start!
  "A conversation on `target` ({:kind \"node\" :id …}, {:kind \"edge\" :from
   :type :to}, {:kind \"graph\"} …) of graph `gid` with its first message —
   `ai`: the assistant's words (a question a reading raised), `source` the
   passage it came from, `key`: started once (the server answers with the
   one already started under it). `messages` [{:text :ai}] instead of
   `text`: a transcript. A promise of the conversation."
  [gid target text & [{:keys [ai source mentions key messages]}]]
  (p/let [c (call! gid (cond-> {:op "start" :target target :author (identity/current)}
                         messages (assoc :messages messages) (not messages) (assoc :text text)
                         ai (assoc :ai true) (seq source) (assoc :source source) (seq key) (assoc :key key)
                         (seq mentions) (assoc :mentions mentions)))]
    (when-not ai (swap! opened conj (:id c)))
    (when (and (not ai) (calls-ai? text)) (ask! gid c))
    (wrote! gid c)))

(defn- post! [gid id text mentions]
  (p/let [c (call! gid (cond-> {:op "post" :id id :text text :author (identity/current)} (seq mentions) (assoc :mentions mentions)))]
    (when (calls-ai? text) (ask! gid c))
    (wrote! gid c)))

(defn- status! [gid id op & [extra]] (p/let [c (call! gid (merge {:op op :id id :author (identity/current)} extra))] (wrote! gid c)))

(defn resolve!
  "Conversation `id` of graph `gid` resolved by the person, with `note` (and
   the `change` event it led to). A promise."
  [gid id note & [change]]
  (status! gid id "resolve" (cond-> {:note note} change (assoc :change change))))

(defn ask!
  "The assistant asked into conversation `c` of graph `gid`: it reads it
   (`loretile.chat`'s `answer!`) and answers there as «Assistant», the
   changes it proposes as cards. «thinking…» meanwhile; a failure — a budget
   refusal in its own words — said in the conversation, never a banner."
  [gid {:keys [id] :as c}]
  (when-let [answer! (:answer! @assistant)]
    (when-not (@thinking id)
      (swap! thinking conj id)
      (swap! ai-errors dissoc id)
      (-> (p/let [{:keys [text cards]} (answer! gid c)
                  c2 (call! gid (cond-> {:op "post" :id id :text text :author (identity/current) :ai true} (seq cards) (assoc :cards cards)))]
            (wrote! gid c2))
          (p/catch (fn [e] (swap! ai-errors assoc id (if (:budget (ex-data e))
                                                      (ex-message e)
                                                      (t :ui/conv-ai-failed {"{why}" (ex-message e)})))))
          (p/finally #(swap! thinking disj id))))))

;; --- the assistant's change cards -----------------------------------------------------

(defonce ^:private deciding (r/atom #{}))     ; [message-id card-id] being written
(defonce ^:private card-errors (r/atom {}))   ; [message-id card-id] → why it was not written

(defn- title-of [id] (or (get-in (store/kg) [:concepts id :title]) id))

(defn card-line
  "A proposed change in words: «New node: X», «New link: A —reads as→ B» …"
  [{:keys [kind node title from type to]}]
  (let [link #(str (title-of from) " —" (or (:label (profile/relation (store/profile) (keyword type))) type) "→ " (title-of to))]
    (case kind
      "node" (t :ui/conv-card-node {"{title}" title})
      "link" (t :ui/conv-card-link {"{link}" (link)})
      "edit" (t :ui/conv-card-edit {"{title}" (title-of node)})
      "remove" (t :ui/conv-card-remove {"{title}" (title-of node)})
      "unlink" (t :ui/conv-card-unlink {"{link}" (link)})
      (str kind))))

(defn- decide!
  "Card `card` of message `mid` in conversation `cid` accepted — written
   through the guard as the person (`apply!`) — or discarded; the
   conversation notes it."
  [gid cid mid card status]
  (let [k [mid (:id card)] acc? (= "accepted" status)]
    (swap! deciding conj k)
    (swap! card-errors dissoc k)
    (-> (p/let [{:keys [error change]} (if acc? ((:apply! @assistant) card) {})]
          (if error
            (swap! card-errors assoc k error)
            (p/let [c (call! gid (cond-> {:op "decide" :id cid :message mid :card (:id card) :status status :author (identity/current)
                                          :text (t (if acc? :ui/conv-card-accepted-note :ui/conv-card-discarded-note) {"{what}" (card-line card)})}
                                   change (assoc :change change)))]
              (wrote! gid c))))
        (p/catch (fn [e] (swap! card-errors assoc k (ex-message e))))
        (p/finally #(swap! deciding disj k)))))

(defn- change-card
  "One change the assistant proposed, under its message: what it is, why,
   and Accept / Discard (on the open graph) — or who decided it; an accepted
   one offers «Resolve with this change» while the conversation is open."
  [gid {cid :id :keys [status]} mid {:keys [kind lines why] :as card}]
  (let [k [mid (:id card)] decided (:status card)]
    [:div.conv-chg {:class (str "k-" kind (when decided (str " " decided))) :data-card (:id card)}
     [:b.conv-chg-what (card-line card)]
     (when (and (= "node" kind) (seq (:definition card))) [:p.conv-chg-def (:definition card)])
     (for [[i [f old new]] (map-indexed vector lines)]
       ^{:key i} [:p.chg-line (when (seq f) [:span.muted (str f ": ")]) (when (seq old) [:s old]) (when (seq old) " → ") [:ins new]])
     (when (seq why) [:p.muted.conv-chg-why "«" why "»"])
     (cond
       decided
       [:p.muted.conv-chg-decided
        (t (if (= "accepted" decided) :ui/conv-card-accepted-by :ui/conv-card-discarded-by) {"{name}" (:name card)})
        (when (and (= "accepted" decided) (:change card) (= "open" status))
          [:button.conv-resolve-with {:on-click #(resolve! gid cid (card-line card) (:change card))} (t :ui/conv-resolve-with)])]
       (and (= gid @store/current) (:apply! @assistant))
       [:div.row
        [:button.primary.conv-chg-accept {:disabled (contains? @deciding k) :on-click #(decide! gid cid mid card "accepted")} (t :ui/conv-card-accept)]
        [:button.conv-chg-discard {:disabled (contains? @deciding k) :on-click #(decide! gid cid mid card "discarded")} (t :ui/conv-card-discard)]])
     (when-let [e (get @card-errors k)] [:p.conv-error {:role "alert"} e])]))

;; --- what is on what -------------------------------------------------------------------

(defn on-node?
  "Is conversation `c` on node `nid` — the node, or material or a question on it?"
  [nid {{:keys [kind id node]} :target}]
  (or (and (= "node" kind) (= nid id)) (and (#{"object" "item"} kind) (= nid node))))

(defn on-edge? [[from type to] {{:keys [kind] :as tg} :target}]
  (and (= "edge" kind) (= [from (name type) to] [(:from tg) (:type tg) (:to tg)])))

(defn on-graph? [c] (= "graph" (get-in c [:target :kind])))

(defonce ^:private marks (atom [nil #{}]))

(defn marked
  "The nodes of the open graph an open conversation is on (a set) — the
   map's marker; empty when the graph has none."
  []
  (let [cs (:conversations (of-graph))
        [k v] @marks]
    (if (identical? k cs)
      v
      (let [v (set (for [{{:keys [kind id node]} :target :as c} cs :when (= "open" (:status c))]
                     (if (= "node" kind) id node)))]
        (reset! marks [cs (disj v nil)])
        (disj v nil)))))

(defn open-count
  "How many conversations of the open graph are open (the server's), or nil."
  []
  (get-in (of-graph) [:counts :open]))

;; --- the composer: the name asked once, «@» mentions -----------------------------------

(defn- name-form []
  (let [typed (r/atom "")]
    (fn []
      [:div.conv-name
       [:label (t :ui/conv-your-name)
        [:input.conv-name-input {:default-value "" :max-length 100 :on-change #(reset! typed (.. % -target -value))
                                 :on-key-down #(when (= "Enter" (.-key %)) (identity/ensure-name! @typed))}]]
       [:button.primary.conv-name-save {:on-click #(identity/ensure-name! @typed)} (t :ui/conv-name-save)]])))

(defn- mention-at
  "The «@word» being typed just before the caret: [start word], or nil."
  [text caret]
  (when-let [[m w] (re-find #"(?:^|\s)@([^\s@]{0,30})$" (subs text 0 caret))]
    [(- caret (count w) 1) w]))

(defn composer
  "Where a message is written: semi-controlled (the map redraws under it).
   Before the person's first message, their name (`name-form`). «@» lists
   the people of graph `gid`; a pick writes «@Name» and remembers their id.
   `send!` gets the text and the mentioned ids and returns a promise."
  [_]
  (let [text (r/atom "") picked (r/atom {}) menu (r/atom nil) err (r/atom nil) busy (r/atom false) el (atom nil)]
    (fn [{:keys [gid send! label placeholder]}]
      (if-not (identity/named?)
        [name-form]
        (let [ai-word (t :ui/conv-ai-mention)
              ;; the assistant first, when asked for by any of its names
              matches (when-let [[_ w] @menu]
                        (let [w (str/lower-case w)]
                          (take 6 (concat (when (and (:answer! @assistant) (llm/ready?)
                                                     ;; i18n-ignore — the names it answers to in every language
                                                     (some #(str/starts-with? % w) ["assistant" "ассистент" "assistent" ai-word]))
                                            [{:id "assistant" :name ai-word}])
                                          (filter #(str/starts-with? (str/lower-case (:name %)) w) (people-of gid))))))
              pick! (fn [{:keys [id name]}]
                      (let [^js ta @el [at w] @menu v (.-value ta)
                            v2 (str (subs v 0 at) "@" name " " (subs v (+ at 1 (count w))))]
                        (set! (.-value ta) v2)
                        (reset! text v2)
                        (swap! picked assoc name id)
                        (reset! menu nil)
                        (.focus ta)))
              go! (fn []
                    (let [v (str/trim @text)]
                      (when (and (seq v) (not @busy))
                        (reset! busy true) (reset! err nil)
                        (-> (send! v (vec (distinct (keep (fn [[n id]] (when (and (not= "assistant" id) (str/includes? v (str "@" n))) id)) @picked))))
                            (p/then (fn [_] (when-let [^js ta @el] (set! (.-value ta) "")) (reset! text "") (reset! picked {})))
                            (p/catch (fn [e] (reset! err (ex-message e))))
                            (p/finally #(reset! busy false))))))]
          [:div.conv-composer
           [:textarea.conv-text {:ref #(reset! el %) :default-value "" :rows 2 :max-length 4000
                                 :placeholder (or placeholder (t :ui/conv-placeholder))
                                 :on-change (fn [^js e]
                                              (let [ta (.-target e) v (.-value ta)]
                                                (reset! text v)
                                                (reset! menu (mention-at v (.-selectionStart ta)))))
                                 :on-key-down (fn [^js e]
                                                (cond (and (= "Enter" (.-key e)) (seq matches)) (do (.preventDefault e) (pick! (first matches)))
                                                      (= "Escape" (.-key e)) (reset! menu nil)
                                                      (and (= "Enter" (.-key e)) (or (.-ctrlKey e) (.-metaKey e))) (do (.preventDefault e) (go!))))}]
           (when (seq matches)
             [:ul.conv-mentions {:role "listbox"}
              (for [{:keys [id name] :as pp} matches]
                ^{:key id}
                [:li [:button.conv-mention {:on-mouse-down #(.preventDefault %) :on-click #(pick! pp)} "@" name]])])
           (when @err [:p.conv-error {:role "alert"} @err])
           [:button.primary.conv-send {:disabled (or @busy (str/blank? @text)) :on-click go!} (or label (t :ui/conv-send))]])))))

;; --- a conversation -------------------------------------------------------------------

(defn- when-said [at] (when at (.toLocaleString (js/Date. at) (name @i18n/locale) #js {:dateStyle "medium" :timeStyle "short"})))

(defn- who [{:keys [author name]}] (if (= "assistant" author) (t :ui/conv-ai) name))

(defn- said
  "A message's text, the «@Name» of each person it mentions marked."
  [gid {:keys [text mentions]}]
  (let [names (keep #(some (fn [pp] (when (= % (:id pp)) (:name pp))) (people-of gid)) mentions)]
    (if (empty? names)
      text
      (let [re (js/RegExp. (str "(" (str/join "|" (map #(str "@" (str/replace % #"[.*+?^${}()|\[\]\\]" "\\$&")) names)) ")"))]
        (for [[i part] (map-indexed vector (str/split text re))]
          (if (odd? i) ^{:key i} [:b.conv-at part] part))))))

(defn thread
  "Conversation `c` of graph `gid` as a chat: every message with who and
   when, a composer while it is open, Resolve / Reopen."
  [gid {:keys [id messages status resolved] :as c}]
  ;; shown = read (after the render: never a swap during it)
  (when (> (count messages) (get @seen id 0)) (js/setTimeout #(seen! c) 0))
  [:div.conv-thread
   (for [{mid :id :keys [at source] :as m} messages]
     ^{:key mid}
     [:div.conv-msg {:class (when (= "assistant" (:author m)) "ai")}
      [:div.conv-meta [:span.conv-who (who m)] " · " [:span.conv-when (when-said at)]]
      [:p.conv-said (said gid m)]
      (when (seq source) [:blockquote.conv-source [:span.muted (t :ui/conv-source)] " «" source "»"])
      (when (seq (:cards m))
        [:div.conv-chgs
         (for [card (:cards m)] ^{:key (:id card)} [change-card gid c mid card])])])
   (when (contains? @thinking id)
     [:p.conv-thinking {:role "status"} [:span.work-dot] (t :ui/conv-thinking)])
   (when-let [e (get @ai-errors id)] [:p.conv-ai-error {:role "alert"} e])
   (when (and resolved (= "resolved" status))
     [:p.muted.conv-resolved-note (t :ui/conv-resolved-by {"{name}" (:name resolved) "{when}" (when-said (:at resolved))})
      (when (seq (:note resolved)) (str " — " (:note resolved)))])
   (when (= "open" status)
     [composer {:gid gid :send! #(post! gid id %1 %2)}])
   [:div.row.conv-acts
    (when (and (= "open" status) (:answer! @assistant) (llm/ready?))
      [:button.conv-ask {:disabled (contains? @thinking id) :on-click #(ask! gid c)} [icons/icon :chat] (t :ui/conv-ask)])
    (if (= "open" status)
      [:button.conv-resolve {:on-click #(status! gid id "resolve")} (t :ui/conv-resolve)]
      [:button.conv-reopen {:on-click #(status! gid id "reopen")} (t :ui/conv-reopen)])]])

(defn- clip [s n] (let [s (str s)] (if (> (count s) n) (str (subs s 0 n) "…") s)))

(defn- row
  "One conversation folded: its first message, how many, open or resolved,
   a dot when new — a tap opens it as a chat."
  [gid {:keys [id messages status] :as c}]
  (let [open? (contains? @opened id)]
    [:div.conv {:class (str status (when open? " expanded")) :data-id id}
     [:button.conv-head {:aria-expanded open? :on-click #(swap! opened (if open? disj conj) id)}
      (when (new? c) [:span.conv-new {:title (t :ui/conv-new) :aria-label (t :ui/conv-new)}])
      [:span.conv-first (clip (:text (first messages)) 140)]
      [:span.conv-n [icons/icon :chat] (count messages)]
      [:span.conv-status (t (if (= "open" status) :ui/conv-open :ui/conv-resolved))]]
     (when open? [thread gid c])]))

(defn section
  "The conversations on one entity of graph `gid` — those `pred` keeps —
   open ones first, resolved ones folded under «Resolved (n)»; «Start a
   conversation» (`start` names the button) on `target`."
  [{:keys [gid]}]
  (refresh! gid)   ; others may have written since
  (let [starting (r/atom false)]
    (fn [{:keys [gid target pred start heading]}]
      (let [cs (filter pred (:conversations (of-graph gid)))
            open (filter #(= "open" (:status %)) cs)
            done (remove #(= "open" (:status %)) cs)]
        [:div.conversations
         (when (seq cs) [:h3 [icons/icon :chat] (t (or heading :ui/conv-heading) {"{n}" (count open)})])
         (for [c (sort-by :changed > open)] ^{:key (:id c)} [row gid c])
         (when (seq done)
           [:details.conv-done
            [:summary (t :ui/conv-resolved-n {"{n}" (count done)})]
            (for [c (sort-by :changed > done)] ^{:key (:id c)} [row gid c])])
         (if @starting
           [:div.conv-new-form
            [composer {:gid gid :label (t :ui/conv-start)
                       :send! (fn [text ms] (p/then (start! gid target text {:mentions ms}) #(reset! starting false)))}]
            [:button.conv-cancel {:on-click #(reset! starting false)} (t :ui/cancel)]]
           [:button.conv-start-btn {:on-click #(reset! starting true)} [icons/icon :chat] (t (or start :ui/conv-start))])]))))

;; --- the person's own list ------------------------------------------------------------

(def ^:private tabs [[:mentioned :ui/conv-tab-mentioned] [:mine :ui/conv-tab-mine] [:open :ui/conv-tab-open]
                     [:resolved :ui/conv-tab-resolved] [:all :ui/conv-tab-all]])

(defn- about
  "What a conversation is on, in words (the server's :title)."
  [{{:keys [kind]} :target :keys [title removed]}]
  (str (case kind
         "object" (t :ui/conv-on-object {"{title}" title})
         "item" (t :ui/conv-on-item {"{title}" title})
         "view" (t :ui/conv-on-view {"{title}" title})
         "graph" (t :ui/conv-on-graph {"{title}" title})
         title)
       (when removed (t :ui/conv-removed))))

(defn page
  "#/conversations — the person's own view of every graph's conversations:
   «Mentioned» (they are @mentioned), «Mine» (they started it or wrote in
   it), «Open», «Resolved», «All»; the first «Mentioned» when one of those is
   open, else «Open»; a search. Each card says what it is on, its graph
   (another than the open one), its first message, last activity, how many
   messages, open or resolved, a dot when new; a tap — `open!` — takes it
   to its entity."
  [_]
  (let [tab (r/atom nil) q (r/atom "") shown (r/atom nil) seq-n (atom 0) timer (atom nil)
        load! (fn []
                (let [me (:id (identity/current)) n (swap! seq-n inc)
                      body (cond-> (case @tab :mentioned {:mentioned me} :mine {:mine me} :open {:status "open"} :resolved {:status "resolved"} {})
                             (not (str/blank? @q)) (assoc :q (str/trim @q)))]
                  (-> (across! body) (p/then #(when (= n @seq-n) (reset! shown (:conversations %)))) (p/catch (fn [_] nil)))))]
    (refresh-mine!)
    ;; first: «Mentioned» when it holds an open one, else «Open»
    (-> (across! {:mentioned (:id (identity/current)) :status "open"})
        (p/then #(when (nil? @tab) (reset! tab (if (seq (:conversations %)) :mentioned :open)) (load!)))
        (p/catch #(do (reset! tab :open) (load!))))
    (fn [{:keys [graph-name open!]}]
      [:div.page.conv-page
       [:h2 [icons/icon :chat] (t :ui/conversations)]
       [:div.conv-tabs {:role "tablist"}
        (for [[k label] tabs]
          ^{:key k}
          [:button.conv-tab {:role "tab" :class (str (name k) (when (= k @tab) " on")) :aria-selected (= k @tab)
                             :on-click #(do (reset! tab k) (load!))}
           (t label)
           (when-let [n (case k
                          :mentioned (let [me (:id (identity/current))] (count (filter #(and (new? %) (some (fn [m] (some #{me} (:mentions m))) (:messages %))) @mine)))
                          :mine (let [me (:id (identity/current))] (count (filter #(and (new? %) (some (fn [m] (= me (:author m))) (:messages %))) @mine)))
                          nil)]
             (when (pos? n) [:span.conv-badge n]))])]
       [:input.conv-search {:type "search" :placeholder (t :ui/conv-search) :default-value ""
                            ;; a pause before asking: a query is embedded for its meaning, not every keystroke
                            :on-change #(do (reset! q (.. % -target -value)) (js/clearTimeout @timer) (reset! timer (js/setTimeout load! 250)))}]
       (let [cs @shown]
         (cond
           (nil? cs) [:p.muted "…"]
           (empty? cs) [:p.muted.conv-none (t :ui/conv-none)]
           :else
           [:ul.conv-cards
            (for [{:keys [id graph messages status changed] :as c} cs]
              ^{:key id}
              [:li.conv-card {:class status :data-id id}
               [:button.conv-card-open {:on-click #(do (swap! opened conj id) (seen! c) (open! c))}
                [:span.conv-card-about (when (new? c) [:span.conv-new {:title (t :ui/conv-new) :aria-label (t :ui/conv-new)}]) (about c)]
                (when (not= graph @store/current) [:span.conv-card-graph (graph-name graph)])
                [:span.conv-card-first (clip (:text (first messages)) 200)]
                ;; a search's hit: why it was found, the message that matched best
                (when-let [{:keys [why words message]} (:match c)]
                  [:span.conv-card-why
                   (if (= "meaning" why) (t :ui/conv-why-meaning) (t :ui/conv-why-words {"{words}" (str/join ", " words)}))
                   (when (and message (not= (:id message) (:id (first messages))))
                     [:q.conv-card-quote (str (:name message) ": " (clip (:text message) 160))])])
                [:span.conv-card-meta.muted
                 (t (if (= "open" status) :ui/conv-open :ui/conv-resolved)) " · " [icons/icon :chat] (count messages)
                 " · " (when-said changed)]]])]))])))
