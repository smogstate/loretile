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
   graph's page); the person's own list is `page` (#/conversations). What
   waits for the person — tasks, releases, conversations — is `waiting-page`
   (#/waiting), its count in the top bar.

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
            [loretile.complete :as complete]
            [loretile.fields :as fields]
            [loretile.final :as final]
            [loretile.i18n :as i18n :refer [t]]
            [loretile.icons :as icons]
            [loretile.identity :as identity]
            [loretile.llm :as llm]
            [loretile.wizard-card :as wizard-card]
            [loretile.msgtext :as mt]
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
        ;; the same answer: the same map, nothing re-renders
        (p/then (fn [v] (swap! lists #(if (= v (get % gid)) % (assoc % gid v)))))
        (p/catch (fn [_] nil)))))

(defn of-graph
  "Graph `gid`'s conversations (the open graph's) as last asked — asked once
   when never yet; nil before the first answer."
  [& [gid]]
  (let [gid (or gid @store/current)
        l (get @lists gid)]
    (when (and gid (nil? l) (not (@asking gid)))
      (swap! asking conj gid)
      (p/finally (refresh! gid) (fn [& _] (sync/ask-again! #(swap! asking disj gid)))))
    l))

(defn search!
  "What graph `gid`'s conversations say about `query` — the server's index,
   words and meaning, best first, each with its :match. A promise of the list."
  [gid query & [limit]]
  (p/then (call! gid {:op "search" :query query :limit (or limit 20)}) :conversations))

(defonce opener (atom nil))   ; ui's: (fn [conversation]) — onto its entity (a link's panel is ui's)
(defonce scroll-to (atom nil))   ; a conversation opened from elsewhere: scrolled into view once it shows

(declare seen!)

(defn go!
  "Conversation `c` open on its entity (its graph's deep link): from the
   page, the palette, an answer's chip."
  [c]
  (swap! opened conj (:id c))
  (reset! scroll-to (:id c))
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
        (p/then (fn [[a b]] (let [v (vec (vals (into {} (map (juxt :id identity)) (concat (:conversations a) (:conversations b)))))]
                              (swap! mine #(if (= v %) % v)))))
        (p/catch (fn [_] nil)))))

;; --- task cards: «My tasks» (wiki/Cards.md) ----------------------------------------------
;; Cards a client (Flow …) posts into a conversation and a person decides. The
;; server keeps them (`POST /api/tasks`); the inbox is asked again only when the
;; person's own stamp moves. A decision goes to the client that posted the card
;; when it decides at an edge of its own (the card's `decide-url`, with an E18
;; ticket from `api/ticket`); else straight to the server's claim as the person.

(defonce tasks (r/atom nil))   ; «My tasks»: [card …], by deadline — nil before the first answer
(defonce ^:private tasks-more (r/atom false))   ; there are more than the server lists (cards/inbox-cap)
(defonce ^:private task-stamp (atom nil))
(defonce ^:private task-errors (r/atom {}))   ; card id → {:title :why} its decision was refused
(defonce ^:private task-busy (r/atom #{}))

(defn- post-edn!
  "POST `body` as EDN to `url` → a promise of the JSON answer; a refusal
   rejects with {:status :body} (the answer read)."
  [url body]
  (-> (js/fetch url #js {:method "POST" :headers #js {"content-type" "application/edn"} :body (pr-str body)})
      (p/then (fn [^js r] (p/let [text (.text r)
                                  v (try (json text) (catch :default _ {:error text}))]
                            (if (.-ok r) v (p/rejected (ex-info (or (:error v) (str "HTTP " (.-status r))) {:status (.-status r) :body v}))))))))

(defn- tasks! [body] (post-edn! "api/tasks" (assoc body :author (identity/current))))

(defn refresh-tasks!
  "The person's open task cards asked again. A promise."
  []
  (-> (tasks! {:op "inbox"})
      (p/then (fn [{ts :tasks more :more}] (reset! tasks-more (boolean more)) (let [v (vec ts)] (swap! tasks #(if (= v %) % v)))))
      (p/catch (fn [_] nil))))

;; --- «Waiting for me» (loretile.server.waiting) --------------------------------------------

(defonce waiting (r/atom nil))   ; {:count :more? :rows? :error?} — the count from every poll, the rows once asked for

(defn refresh-waiting!
  "What waits for the person asked again: the list, and its count with it. A promise."
  []
  (-> (post-edn! "api/waiting" {:author (identity/current)})
      (p/then (fn [{:keys [rows more]}] (reset! waiting (cond-> {:count (count rows) :rows rows} more (assoc :more true)))))
      (p/catch #(swap! waiting assoc :error (ex-message %)))))

(defn- refusal-words
  "A decision's refusal in the person's words: past the deadline, decided
   or withdrawn already (by whom), not theirs to decide — else the reason."
  [e]
  (let [{:keys [status body]} (ex-data e)]
    (cond ;; Flow's edge did not answer (or its gateway said it is down): the card was never claimed
          (and (:unreachable (ex-data e)) (store/flow?)) (t :ui/proc-decide-unavailable)
          (= "expired" (:error body)) (t :ui/task-expired)
          (= "withdrawn" (:status body)) (t :ui/task-withdrawn)
          (:decided-by body) (t :ui/task-taken {"{name}" (or (not-empty (:decider-name body)) (:decided-by body))})
          (= 403 status) (t :ui/task-not-allowed)
          :else (t :ui/task-failed {"{why}" (ex-message e)}))))

(defn- at-edge!
  "Card `c`'s decision sent to its client's edge (`decide-url`) with an E18
   ticket: Authorization: Bearer <ticket>, {card graph outcome values}."
  [{:keys [id client graph decide-url]} outcome values]
  (p/let [{:keys [ticket]} (post-edn! "api/ticket" {:client client :locale (name @i18n/locale)})
          ^js r (-> (js/fetch decide-url #js {:method "POST" :headers #js {"content-type" "application/json" "authorization" (str "Bearer " ticket)}
                                              :body (js/JSON.stringify (clj->js {:card id :graph graph :outcome outcome :values values}))})
                    ;; the edge unreachable: nothing reached it, nothing was decided
                    (p/catch (fn [e] (p/rejected (ex-info (ex-message e) {:unreachable true})))))
          text (.text r)]
    (when-not (.-ok r)
      (p/rejected (ex-info text {:status (.-status r) :unreachable (contains? #{502 503 504} (.-status r))
                                 :body (try (json text) (catch :default _ {:error text}))})))))

(defn decide-task!
  "Card `c` decided `outcome` by the person (its form's `values` to its
   client): at the client's edge when it has one, else claimed here. The
   inbox asked again either way; a refusal said on the card. A promise."
  [{:keys [id decide-url] :as c} outcome & [values]]
  (swap! task-busy conj id)
  (swap! task-errors dissoc id)
  (-> (if decide-url
        (at-edge! c outcome values)
        (tasks! {:op "decide" :id (str (random-uuid)) :card id :outcome outcome}))
      (p/catch (fn [e] (swap! task-errors assoc id {:title (:title c) :why (refusal-words e)})))
      (p/finally #(do (swap! task-busy disj id) (refresh-tasks!) (refresh-waiting!)))))

(defonce ^:private stamp (atom nil))

(defn- poll!
  "Has any conversation changed — or a task card that may be the person's?
   Cheap requests (`{:stamp true}`, the person's own task stamp); only what
   moved is asked again. How much waits for the person is asked beside them."
  []
  (-> (across! {:stamp true})
      (p/then (fn [{s :stamp}] (when (not= s @stamp) (reset! stamp s) (refresh!) (refresh-mine!))))
      (p/catch (fn [_] nil)))
  (let [listed? #(= "#/waiting" js/location.hash)]
    (if (listed?)
      (refresh-waiting!)
      (-> (post-edn! "api/waiting" {:count true :author (identity/current)})
          (p/then #(when-not (or (listed?) (= % (dissoc @waiting :rows :error))) (reset! waiting %)))
          (p/catch (fn [_] nil)))))
  (-> (tasks! {:op "stamp"})
      (p/then (fn [{s :stamp}] (when (not= s @task-stamp) (reset! task-stamp s) (refresh-tasks!))))
      (p/catch (fn [_] nil))))

(defn watch!
  "Conversations kept current without a reload (others write too): asked
   on the graph pull's rhythm, every 10 s while the tab is visible, at once
   when it shows again — the open conversation, the map's dots, the badges."
  []
  (poll!)
  (js/setInterval #(when-not js/document.hidden (poll!)) 10000)
  (.addEventListener js/document "visibilitychange" #(when-not js/document.hidden (poll!))))

;; who talks (access/op-roles "conversations"): anyone who may READ the graph starts,
;; posts, @mentions — a demo's original and a graph shared as viewer too: a conversation
;; is no graph write. Only the global «viewer» role writes nothing (main/role-refusal).
(defn- mute? "Writes this person nothing in any conversation?" [] store/viewer?)

(defn- may-resolve?
  "May this person resolve or reopen conversation `c` of `gid`: they started
   it, or they write the graph."
  [gid c]
  (and (not (mute?)) (or (not (store/read-only? gid)) (= (:id (identity/current)) (get-in c [:opened :by])))))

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
  (refresh-waiting!)
  c)

(declare ask!)

(defn start!
  "A conversation on `target` ({:kind \"node\" :id …}, {:kind \"edge\" :from
   :type :to}, {:kind \"graph\"} …) of graph `gid` with its first message —
   `ai`: the assistant's words (a question a reading raised), `source` the
   passage it came from, `key`: started once (the server answers with the
   one already started under it). `messages` [{:text :ai}] instead of
   `text`: a transcript. `cards` (with `ai`): changes its first message
   proposes, decidable there (a reading's held item). A promise of the
   conversation."
  [gid target text & [{:keys [ai source mentions key messages cards]}]]
  (p/let [c (call! gid (cond-> {:op "start" :target target :author (identity/current)}
                         messages (assoc :messages messages) (not messages) (assoc :text text)
                         ai (assoc :ai true) (seq source) (assoc :source source) (seq key) (assoc :key key)
                         (seq mentions) (assoc :mentions mentions) (and ai (seq cards)) (assoc :cards cards)))]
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
(defonce ^:private stale (r/atom #{}))        ; [message-id card-id] refused: what it changes changed since it was proposed

(defn- title-in
  "Node `id`'s title — the graph's, else a new node another card of the
   same message proposes (`siblings`), else the id."
  [id siblings]
  (or (some-> (get-in (store/kg) [:concepts id]) (profile/shown :title))
      (some #(when (and (= "node" (:kind %)) (= id (:node %))) (:title %)) siblings)
      id))

(defn card-line
  "A proposed change in words: «New node: X», «New link: A —reads as→ B» …
   — a new node's title read off the card proposing it (`siblings`: the
   cards of the same message)."
  [{:keys [kind node title from type to]} & [siblings]]
  (let [title-of #(title-in % siblings)
        link #(str (title-of from) " —" (profile/label (store/profile) (keyword type)) "→ " (title-of to))]
    (case kind
      "node" (t :ui/conv-card-node {"{title}" title})
      "link" (t :ui/conv-card-link {"{link}" (link)})
      "edit" (t :ui/conv-card-edit {"{title}" (title-of node)})
      "remove" (t :ui/conv-card-remove {"{title}" (title-of node)})
      "unlink" (t :ui/conv-card-unlink {"{link}" (link)})
      (str kind))))

(defn- taken
  "A claim refused because the card is decided already (409, the server
   says who): in plain words — «Иван already accepted this». nil for any
   other refusal."
  [e]
  (when (= 409 (:status (ex-data e)))
    (let [{:keys [decided by-name]} (try (json (:text (ex-data e))) (catch :default _ nil))]
      (when decided
        (t (if (= "discarded" decided) :ui/conv-card-taken-discarded :ui/conv-card-taken-accepted)
           {"{name}" (or (not-empty by-name) (t :ui/someone))})))))

(defn claim!
  "Card `card` of message `mid` in conversation `cid` decided (`status`)
   by the person ON THE SERVER FIRST — atomically, once — before anything
   is written to the graph; `change`: the id the accept's event will carry.
   A promise of the conversation; decided already, it rejects with who did
   it in words (ex-data :taken) and the caller writes nothing."
  [gid cid mid card status change & [siblings]]
  (-> (call! gid (cond-> {:op "decide" :id cid :message mid :card (:id card) :status status :author (identity/current)
                          :text (t (if (= "accepted" status) :ui/conv-card-accepted-note :ui/conv-card-discarded-note)
                                   {"{what}" (card-line card siblings)})}
                   change (assoc :change change)))
      (p/catch (fn [e] (p/rejected (if-let [w (taken e)] (ex-info w {:taken true}) e))))))

(defn release!
  "The person's claim of card `card` given back — the graph refused its
   change — so it can be tried again. A promise of the conversation."
  [gid cid mid card change]
  (call! gid {:op "release" :id cid :message mid :card (:id card) :change change :author (identity/current)}))

(defn- needs-first
  "A link card whose end is a new node another card of the same message
   proposes, not accepted yet: that node's title (it must go in first)."
  [{:keys [kind from to]} siblings]
  (when (= "link" kind)
    (some (fn [end] (when (nil? (get-in (store/kg) [:concepts end]))
                      (some #(when (and (= "node" (:kind %)) (= end (:node %)) (not= "accepted" (:status %))) (:title %)) siblings)))
          [from to])))

(defn- settled!
  "A card of the first message of a reading's held item (key «held:…»)
   decided here: when it was the last undecided one, the conversation is
   resolved, as deciding it in the reader's pile resolves it."
  [gid {cid :id :keys [messages status]} mid card-status]
  (let [m (first messages)]
    (when (and (= "open" status) (= mid (:id m)) (str/starts-with? (str (:key m)) "held:") (every? :status (:cards m)))
      (let [{:keys [id name]} (identity/current)]
        (resolve! gid cid (t (if (= "accepted" card-status) :chat/held-accepted :chat/held-discarded)
                             {"{name}" (or (not-empty (str/trim (str name))) id)}))))))

(defn- decide!
  "Card `card` of message `m` in conversation `c` accepted or discarded:
   CLAIMED on the server first (`claim!` — decided once, so a stale Accept
   or two people at the same moment write it once), then an accept's change
   written through the guard as the person (`apply!`); refused, the claim is
   given back (`release!`) and the card says why — refused because what it
   changes changed since it was proposed (:stale-base), it asks for a second
   look (`stale`). A link whose new end is still a card here says to accept
   that one first."
  [gid {cid :id} {mid :id siblings :cards} card status]
  (let [k [mid (:id card)] acc? (= "accepted" status)]
    (if-let [first-title (when acc? (needs-first card siblings))]
      (swap! card-errors assoc k (t :ui/conv-card-first {"{title}" first-title}))
      (do
        (swap! deciding conj k)
        (swap! card-errors dissoc k)
        (-> (p/let [change (when acc? (str (random-uuid)))
                    claimed (claim! gid cid mid card status change siblings)
                    {:keys [error] old :stale} (when acc? (p/catch ((:apply! @assistant) card change) (fn [e] {:error (ex-message e)})))]
              (swap! stale (if old #(conj % k) #(disj % k)))
              (if error
                (do (when-not old (swap! card-errors assoc k error))
                    (-> (release! gid cid mid card change) (p/then #(wrote! gid %)) (p/catch (fn [_] (refresh! gid)))))
                (do (wrote! gid claimed)
                    (settled! gid claimed mid status))))
            (p/catch (fn [e] (swap! card-errors assoc k (ex-message e)) (when (:taken (ex-data e)) (refresh! gid))))
            (p/finally #(swap! deciding disj k)))))))

(defn- change-card
  "One change the assistant proposed, under its message `m`: what it is,
   why, and Accept / Discard (on the open graph, never on a read-only
   original) — or who decided it; an accepted one offers «Resolve with this
   change» while the conversation is open."
  [gid {cid :id :keys [status] :as c} {mid :id siblings :cards :as m} {:keys [kind lines why] :as card}]
  (let [k [mid (:id card)] decided (:status card)
        ;; changed since it was proposed: a second look, its node's values NOW beside the proposal
        again (and (not decided) (contains? @stale k))
        lines (or (when again (some-> (:now @assistant) (apply [card]))) lines)]
    [:div.conv-chg {:class (str "k-" kind (when decided (str " " decided)) (when again " stale")) :data-card (:id card)}
     [:b.conv-chg-what (card-line card siblings)]
     (when again [:p.conv-stale {:role "alert"} (t :chat/stale-card)])
     (when (and (= "node" kind) (seq (:definition card))) [:p.conv-chg-def (:definition card)])
     (for [[i [f old new]] (map-indexed vector lines)]
       ^{:key i} [:p.chg-line (when (seq f) [:span.muted (str f ": ")]) (when (seq old) [:s old]) (when (seq old) " → ") [:ins new]])
     (when (seq why) [:p.muted.conv-chg-why "«" why "»"])
     (cond
       decided
       [:p.muted.conv-chg-decided
        (t (if (= "accepted" decided) :ui/conv-card-accepted-by :ui/conv-card-discarded-by) {"{name}" (:name card)})
        (when (and (= "accepted" decided) (:change card) (= "open" status) (may-resolve? gid c))
          [final/button :button.conv-resolve-with {:on-click #(resolve! gid cid (card-line card siblings) (:change card))} (t :ui/conv-resolve-with)])]
       ;; accepting WRITES the graph: an editor's (access/op-roles: decide); others are told why
       (store/read-only? gid)
       [:p.muted.conv-chg-editor-only (t (if (store/demo-original? gid) :ui/conv-demo-read-only :ui/conv-card-editor-only))]
       ;; «Apply anyway»: the same card made on the graph as its rows stand now — what it shows
       (and again (= gid @store/current) (:apply! @assistant))
       ;; keyed: another button than the Accept it comes in place of (final/button's own rest)
       ^{:key "again"}
       [:div.row
        [final/button :button.primary.conv-stale-apply {:disabled (contains? @deciding k)
                                           :on-click #(decide! gid c m (assoc card :base (store/seed-head gid)) "accepted")} (t :chat/stale-apply)]
        [final/button :button.conv-chg-discard {:disabled (contains? @deciding k) :on-click #(decide! gid c m card "discarded")} (t :ui/conv-card-discard)]]
       (and (= gid @store/current) (:apply! @assistant))
       [:div.row
        [final/button :button.primary.conv-chg-accept {:disabled (contains? @deciding k) :on-click #(decide! gid c m card "accepted")} (t :ui/conv-card-accept)]
        [final/button :button.conv-chg-discard {:disabled (contains? @deciding k) :on-click #(decide! gid c m card "discarded")} (t :ui/conv-card-discard)]])
     (when-let [e (get @card-errors k)] [:p.conv-error {:role "alert"} e])]))

;; --- what is on what -------------------------------------------------------------------

(defn on-node?
  "Is conversation `c` on node `nid` — the node, or material or a question on it?"
  [nid {{:keys [kind id node]} :target}]
  (or (and (= "node" kind) (= nid id)) (and (#{"object" "item"} kind) (= nid node))))

(defn on-edge? [[from type to] {{:keys [kind] :as tg} :target}]
  (and (= "edge" kind) (= [from (name type) to] [(:from tg) (:type tg) (:to tg)])))

(defn on-graph?
  "Is conversation `c` read on the graph's own page (#/conversations/graph):
   about the graph, a saved view of it, or what is gone from it?"
  [c]
  (or (:removed c) (#{"graph" "view"} (get-in c [:target :kind]))))

(defonce ^:private marks (atom [nil #{}]))

(defn marked
  "The nodes of the open graph an open conversation is on (a set) — the
   map's marker: a node's, material's node, BOTH ends of a link's (as the
   Views drop-down's «Open conversations» counts them); empty when the
   graph has none."
  []
  (let [cs (:conversations (of-graph))
        [k v] @marks]
    (if (identical? k cs)
      v
      (let [v (disj (set (for [{{:keys [kind id node from to]} :target :as c} cs :when (= "open" (:status c))
                               n (case kind "node" [id] "edge" [from to] [node])]
                           n))
                    nil)]
        (reset! marks [cs v])
        v))))

(defn open-count
  "How many conversations of the open graph are open (the server's), or nil."
  []
  (get-in (of-graph) [:counts :open]))

(defn open-on-graph
  "How many open conversations of the open graph are `on-graph?` — no node of
   the map stands for them."
  []
  (count (filter #(and (= "open" (:status %)) (on-graph? %)) (:conversations (of-graph)))))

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

(defn- coarse?
  "A touch screen: Enter is a new line there, the send button sends."
  []
  (boolean (some-> (js/window.matchMedia "(pointer: coarse)") .-matches)))

(defn- fit!
  "The field as tall as its text — CSS caps it near six lines, then it scrolls."
  [^js ta]
  (when ta (set! (.. ta -style -height) "auto") (set! (.. ta -style -height) (str (.-scrollHeight ta) "px"))))

(defn composer
  "Where a message is written: semi-controlled (the map redraws under it),
   pinned under the messages, growing to about six lines. Before the
   person's first message, their name (`name-form`). «@» completes PEOPLE of
   graph `gid` — the server's `people {q}` (only those with a role on the
   graph, and who took part), the assistant first when it matches — through
   `loretile.complete`, the assistant composer's list and keys; a pick writes
   «@Name» and remembers their id. Enter sends, Shift+Enter a new line (on
   touch, Enter a new line and the button sends). `send!` gets the text and
   the mentioned ids and returns a promise."
  [_]
  (let [text (r/atom "") picked (r/atom {}) menu (r/atom nil) sel (r/atom 0)
        found (r/atom nil)   ; {:q :rows} — the server's answer for q
        timer (atom nil) err (r/atom nil) busy (r/atom false) el (atom nil)]
    (fn [{:keys [gid send! label placeholder]}]
      (if-not (identity/named?)
        [name-form]
        (let [ai-word (t :ui/conv-ai-mention)
              ;; what is offered NOW, read from the atoms (keys faster than a render)
              offered (fn []
                        (when-let [[_ w] @menu]
                          (let [lw (str/lower-case w)]
                            (vec (take 8 (concat (when (and (:answer! @assistant) (llm/ready?)
                                                            ;; i18n-ignore — the names it answers to in every language
                                                            (some #(str/starts-with? % lw) ["assistant" "ассистент" "assistent" ai-word]))
                                                   [{:id "assistant" :name ai-word :label (str "@" ai-word)}])
                                                 (when (= w (:q @found)) (:rows @found))))))))
              rows (offered)
              i (min @sel (max 0 (dec (count rows))))
              pick! (fn [{:keys [id name]}]
                      (let [^js ta @el [at w] @menu v (.-value ta)
                            ins (str "@" name " ")
                            v2 (str (subs v 0 at) ins (subs v (+ at 1 (count w))))]
                        (set! (.-value ta) v2)
                        (reset! text v2)
                        (swap! picked assoc name id)
                        (when (not= "assistant" id) (swap! people update gid #(vec (distinct (conj (vec %) {:id id :name name})))))
                        (reset! menu nil)
                        (.focus ta)
                        (let [c (+ at (count ins))] (.setSelectionRange ta c c))))
              ask! (fn [w]
                     (js/clearTimeout @timer)
                     (when (not= w (:q @found))
                       (reset! timer (js/setTimeout
                                      #(-> (call! gid {:op "people" :q w})
                                           (p/then (fn [ps] (reset! found {:q w :rows (mapv (fn [{:keys [name email] :as pp}]
                                                                                              (assoc pp :label (str "@" name)
                                                                                                     :hint (when (and (seq email) (not= email name)) email)))
                                                                                            ps)})))
                                           (p/catch (fn [_] (reset! found {:q w :rows []}))))
                                      150))))
              go! (fn []
                    (let [v (str/trim @text)]
                      (when (and (seq v) (not @busy))
                        (reset! busy true) (reset! err nil)
                        (-> (send! v (vec (distinct (keep (fn [[n id]] (when (and (not= "assistant" id) (str/includes? v (str "@" n))) id)) @picked))))
                            (p/then (fn [_] (when-let [^js ta @el] (set! (.-value ta) "") (fit! ta)) (reset! text "") (reset! picked {})))
                            (p/catch (fn [e] (reset! err (ex-message e))))
                            (p/finally #(reset! busy false))))))
              open? (boolean (seq rows))]
          ;; {}: a nil in its place is taken for the props, and the error coming then made the field anew, empty
          [:div.conv-composer {}
           (when @err [:p.conv-error {:role "alert"} @err])
           [:div.conv-field
            [:textarea.conv-text {:ref #(reset! el %) :default-value "" :rows 1 :max-length 4000
                                  :placeholder (or placeholder (t :ui/conv-placeholder))
                                  :title (t :ui/conv-hint)
                                  :role "combobox" :aria-autocomplete "list" :aria-expanded open?
                                  :aria-controls (str "conv-complete-" gid)
                                  :aria-activedescendant (when open? (str "conv-complete-" gid "-" i))
                                  :on-change (fn [^js e]
                                               (let [ta (.-target e) v (.-value ta) m (mention-at v (.-selectionStart ta))]
                                                 (reset! text v) (reset! sel 0) (fit! ta)
                                                 (reset! menu m)
                                                 (when m (ask! (second m)))))
                                  :on-key-down (fn [^js e]
                                                 (let [rs (offered)]
                                                   (when-not (complete/on-key e rs (min @sel (max 0 (dec (count rs))))
                                                                              {:sel sel :pick! pick! :close! #(reset! menu nil)})
                                                     ;; Enter sends, Shift+Enter a new line — as in the assistant's chat; on touch the button sends
                                                     (when (and (= "Enter" (.-key e)) (not (.-shiftKey e)) (not (.-isComposing e)) (not (coarse?)))
                                                       (.preventDefault e) (go!)))))}]
            [:button.primary.conv-send {:disabled (or @busy (str/blank? @text)) :on-click go!
                                        :title (or label (t :ui/conv-send)) :aria-label (or label (t :ui/conv-send))}
             [icons/icon :send]]]
           ;; after the field in the DOM (drawn above it), as the assistant's
           (when open?
             [complete/options {:id (str "conv-complete-" gid) :class "conv-mentions" :row-class "conv-mention"
                                :label (t :ui/conv-mention-label) :rows rows :i i :pick! pick!}])])))))

;; --- a conversation -------------------------------------------------------------------

(defn- when-said [at] (when at (.toLocaleString (js/Date. at) (name @i18n/locale) #js {:dateStyle "medium" :timeStyle "short"})))

(defn- who [{:keys [author name]}] (case author "assistant" (t :ui/conv-ai) "watch" (t :ui/watch-author) name))

(defn- watch-line
  "A watch's report as ONE line in this person's words — what a card or a
   thread's head shows (the server's own text is for agents and logs)."
  [{:keys [what title added-count removed-count changed-count ended problem report line holds] n-now :count}]
  (cond
    ended (t :ui/watch-ended {"{why}" ended})
    problem (t :ui/watch-problem {"{why}" problem})
    (= "count" report) (t (if holds :ui/watch-said-count :ui/watch-said-count-back)
                          {"{title}" title "{n}" n-now "{op}" (:op line) "{line}" (:n line)})
    :else (str/join " " (remove nil? [(t (if (= "question" what) :ui/watch-said-question :ui/watch-said-view) {"{title}" title})
                                      (when (pos? (or added-count 0)) (t :ui/watch-added {"{n}" added-count}))
                                      (when (pos? (or changed-count 0)) (t :ui/watch-changed {"{n}" changed-count}))
                                      (when (pos? (or removed-count 0)) (t :ui/watch-removed {"{n}" removed-count}))]))))

(defn- text-of
  "Message `m`'s text as this person reads it: a watch's report in their words."
  [m]
  (if (:watch m) (watch-line (:watch m)) (:text m)))

(defn- watch-said
  "A watch's report (loretile.server.watches) in this person's words: what it
   watches (a view: a link to it), the nodes that came in (links), those that
   changed (a watch of changes) and the ones that went — the counts whole,
   the first ones named — or, for a count, that it crossed its line; or that
   the watch ended, or cannot follow what it watches, and why."
  [{:keys [what ref title added removed added-count removed-count named ended problem report changed changed-count line holds] n-now :count}]
  (let [nm (fn [id] (or (get named (keyword id)) (get named id) id))
        what-k (if (= "question" what) :ui/watch-said-question :ui/watch-said-view)]
    (cond
      ended [:span (t :ui/watch-ended {"{why}" ended})]
      problem [:span (t :ui/watch-problem {"{why}" problem})]
      (= "count" report)
      [:<>
       [:span.watch-count (t (if holds :ui/watch-said-count :ui/watch-said-count-back)
                             {"{title}" title "{n}" n-now "{op}" (:op line) "{line}" (:n line)})]
       (when (and (= "view" what) ref) [:<> " " [:a.watch-view {:href (str "#/v/" (js/encodeURIComponent ref))} (t :ui/watch-open-view)]])]
      :else
      [:<>
       [:span (t what-k {"{title}" title})]
       ;; back to what is watched: a view opens by its own link
       (when (and (= "view" what) ref) [:<> " " [:a.watch-view {:href (str "#/v/" (js/encodeURIComponent ref))} (t :ui/watch-open-view)]])
       (when (seq added)
         [:span.watch-added " " (t :ui/watch-added {"{n}" (or added-count (count added))}) " "
          (for [id added] ^{:key id} [:a {:href (str "#/c/" (js/encodeURIComponent id))} (nm id) " "])
          (when (> (or added-count 0) (count added)) (t :ui/watch-more {"{n}" (- added-count (count added))}))])
       (when (seq changed)
         [:span.watch-changed " " (t :ui/watch-changed {"{n}" (or changed-count (count changed))}) " "
          (for [id changed] ^{:key id} [:a {:href (str "#/c/" (js/encodeURIComponent id))} (nm id) " "])
          (when (> (or changed-count 0) (count changed)) (t :ui/watch-more {"{n}" (- changed-count (count changed))}))])
       (when (seq removed)
         [:span.watch-removed " " (t :ui/watch-removed {"{n}" (or removed-count (count removed))}) " "
          (interpose ", " (for [id removed] ^{:key id} [:span (nm id)]))
          (when (> (or removed-count 0) (count removed)) (str " " (t :ui/watch-more {"{n}" (- removed-count (count removed))})))])])))

(def ^:private group-ms "Messages of one author this close together are one group." (* 5 60 1000))

(defn- day-of [at] (when at (.toDateString (js/Date. at))))

(defn- day-label
  "A day separator's words: Today, Yesterday, or the date."
  [at]
  (let [d (day-of at) now (js/Date.)]
    (cond (= d (.toDateString now)) (t :ui/conv-today)
          (= d (.toDateString (js/Date. (- (.getTime now) 86400000)))) (t :ui/conv-yesterday)
          :else (.toLocaleDateString (js/Date. at) (name @i18n/locale) #js {:dateStyle "long"}))))

(defn- hh-mm [at] (when at (.toLocaleTimeString (js/Date. at) (name @i18n/locale) #js {:hour "2-digit" :minute "2-digit"})))

(defn initials
  "«someone.with.long@x» → «SW», «Robert P» → «RP» (the account button too)."
  [nm]
  (let [ws (remove str/blank? (str/split (str/replace (str nm) #"@.*$" "") #"[\s._-]+"))]
    (str/upper-case (apply str (map first (take 2 (or (seq ws) [(str nm)])))))))

(defn hue
  "A person's colour, the same everywhere: a hue from their id (the account button too)."
  [id]
  (mod (reduce #(+ (* 31 %1) (.charCodeAt %2 0)) 7 (str id)) 360))

(defn- avatar [{:keys [author] :as m}]
  (if (= "assistant" author)
    [:span.conv-avatar.ai {:aria-hidden true} "✦"]
    [:span.conv-avatar {:aria-hidden true :style {"--h" (hue author)}} (initials (who m))]))

(declare task-card)
(defonce ^:private task-to (atom nil))   ; the task pressed on `waiting-page`: its card brought into view, as `scroll-to`

(defn- bubble
  "One message as a messenger bubble: the name unless `own` or `grouped`,
   the text formatted (`msgtext/parse`: marks, links, mention chips), the
   time in its corner, then its source, task (the person's own open one as
   its card: decided here) and cards."
  [gid c {:keys [at source] :as m} {:keys [own grouped names me]}]
  (let [ai? (= "assistant" (:author m))]
    [:div.conv-msg {:class [(cond ai? "ai" own "own" :else "other") (when grouped "grouped")] :data-author (:author m)}
     (when-not own (if grouped [:span.conv-avatar.gap] [avatar m]))
     [:div.conv-bubble
      (when-not (or own grouped) [:div.conv-meta [:span.conv-who (who m)]])
      (if (:watch m)
        [:p.conv-said [watch-said (:watch m)]]
        (into [:div.conv-said] (mt/parse (:text m) {:names names :me me :blocks ai?})))
      (when (seq source) [:blockquote.conv-source [:span.muted (t :ui/conv-source)] " «" source "»"])
      (when-let [{:keys [status title outcome decider-name decider] :as task} (:task m)]
        (if-let [own (when (= "open" status) (some #(when (= (:id task) (:id %)) %) @tasks))]
          [:ul.task-cards {:ref (fn [^js el] (when (and el (= (:id own) @task-to))
                                               (reset! task-to nil)
                                               (js/setTimeout #(.scrollIntoView el #js {:block "center"}) 300)))}
           [task-card (dissoc own :conversation) (constantly nil) {:on-decided #(refresh! gid)}]]
          [:p.conv-task {:class status}
           (case status
             "decided" (t :ui/task-line-decided {"{title}" title "{outcome}" outcome "{name}" (or decider-name decider)})
             "withdrawn" (t :ui/task-line-withdrawn {"{title}" title})
             "expired" (t :ui/task-line-expired {"{title}" title})
             (t :ui/task-line-open {"{title}" title}))]))
      (when (seq (:cards m))
        [:div.conv-chgs
         (for [card (:cards m)] ^{:key (:id card)} [change-card gid c m card])])
      [:span.conv-when {:title (when-said at)} (hh-mm at)]]]))

(defn thread
  "Conversation `c` of graph `gid` as a messenger chat: the person's own
   messages right, others' left, the assistant's in its own colour; one
   author's messages within five minutes grouped; a separator per day and
   «New messages» where this browser's unread began; the composer pinned
   under them; Resolve / Reopen. The messages scroll to the newest on open
   and on a new one — unless the reader scrolled up: then a «↓ New messages»
   pill."
  [_ {:keys [id]}]
  (let [unread-from (get @seen id 0)   ; where the unread began when it opened
        box (atom nil) away (atom false) last-n (atom 0) news (r/atom false)
        bottom! (fn [] (when-let [^js b @box] (set! (.-scrollTop b) (.-scrollHeight b)) (reset! news false)))]
    (fn [gid {:keys [id messages status resolved] :as c}]
      ;; shown = read (after the render: never a swap during it)
      (when (> (count messages) (get @seen id 0)) (js/setTimeout #(seen! c) 0))
      (r/after-render (fn []
                        (let [n (count messages)]
                          (cond (not @away) (bottom!)
                                (> n @last-n) (reset! news true))
                          (reset! last-n n))))
      ;; read once here, never inside the lazy `for` (it would not re-render)
      (let [ps (people-of gid)
            me (identity/current)
            names (vec (distinct (keep :name ps)))
            ro? (mute?)
            items (loop [[m & more] messages prev nil k 0 out []]
                    (if (nil? m)
                      out
                      (let [day? (not= (day-of (:at m)) (day-of (:at prev)))
                            unread? (and (pos? unread-from) (= k unread-from) (< k (count messages)))
                            grouped (and prev (not day?) (not unread?) (= (:author m) (:author prev))
                                         (< (- (:at m) (:at prev)) group-ms))]
                        (recur more m (inc k)
                               (cond-> out
                                 day? (conj [:day (:at m)])
                                 unread? (conj [:unread])
                                 true (conj [:msg m grouped]))))))]
        [:div.conv-thread
         [:div.conv-msgs {:ref #(reset! box %)
                          :on-scroll (fn [^js e]
                                       (let [b (.-target e) far (> (- (.-scrollHeight b) (.-scrollTop b) (.-clientHeight b)) 40)]
                                         (reset! away far)
                                         (when-not far (reset! news false))))}
          (for [[n [kind x grouped]] (map-indexed vector items)]
            (case kind
              :day ^{:key (str "d" n)} [:div.conv-day [:span (day-label x)]]
              :unread ^{:key "unread"} [:div.conv-unread [:span (t :ui/conv-new-messages)]]
              ^{:key (:id x)} [bubble gid c x {:own (= (:author x) (:id me)) :grouped grouped :names names :me (:name me)}]))
          (when (contains? @thinking id)
            [:p.conv-thinking {:role "status"} [:span.work-dot] (t :ui/conv-thinking)])
          (when-let [e (get @ai-errors id)] [:p.conv-ai-error {:role "alert"} e])
          (when (and resolved (= "resolved" status))
            [:p.muted.conv-resolved-note (t :ui/conv-resolved-by {"{name}" (:name resolved) "{when}" (when-said (:at resolved))})
             (when (seq (:note resolved)) (str " — " (:note resolved)))])]
         (when @news
           [:button.conv-news {:on-click bottom!} (str "↓ " (t :ui/conv-new-messages))])
         (cond
           ;; the global viewer role: reads only
           ro? [:p.muted.conv-read-only (t :ui/conv-viewer-read-only)]
           (= "open" status) [composer {:gid gid :send! #(do (reset! away false) (post! gid id %1 %2))}])
         (when-not ro?
           [:div.row.conv-acts
            (when (and (= "open" status) (:answer! @assistant) (llm/ready?))
              [:button.conv-ask {:disabled (contains? @thinking id) :on-click #(ask! gid c)} [icons/icon :chat] (t :ui/conv-ask)])
            (when (may-resolve? gid c)
              (if (= "open" status)
                [:button.conv-resolve {:on-click #(status! gid id "resolve")} (t :ui/conv-resolve)]
                [:button.conv-reopen {:on-click #(status! gid id "reopen")} (t :ui/conv-reopen)]))])]))))

(defn- clip [s n] (let [s (str s)] (if (> (count s) n) (str (subs s 0 n) "…") s)))

(declare about)

(defn- row
  "One conversation folded: its first message — after what it was on, when that
   is gone —, how many, open or resolved, a dot when new — a tap opens it as a chat."
  [gid {:keys [id messages status] :as c}]
  (let [open? (contains? @opened id)]
    [:div.conv {:class (str status (when open? " expanded")) :data-id id
                ;; opened from the page, the palette, a chip: brought into view once it shows
                :ref (fn [^js el] (when (and el (= id @scroll-to))
                                    (reset! scroll-to nil)
                                    (when-let [^js d (.closest el "details")] (set! (.-open d) true))   ; a resolved one, folded away
                                    (js/setTimeout #(.scrollIntoView el #js {:block "nearest"}) 250)))}
     [:button.conv-head {:aria-expanded open? :on-click #(swap! opened (if open? disj conj) id)}
      (when (new? c) [:span.conv-new {:title (t :ui/conv-new) :aria-label (t :ui/conv-new)}])
      [:span.conv-first (clip (str (when (:removed c) (str (about c) ": ")) (text-of (first messages))) 140)]
      [:span.conv-n [icons/icon :chat] (count messages)]
      [:span.conv-status (t (if (= "open" status) :ui/conv-open :ui/conv-resolved))]]
     (when open? [thread gid c])]))

(defn section
  "The conversations on one entity of graph `gid` — those `pred` keeps —
   open ones first, resolved ones folded under «Resolved (n)»; «Start a
   conversation» (`start` names the button) on `target`."
  [{:keys [gid]}]
  (refresh! gid)   ; others may have written since
  (reset! card-errors {})   ; what a card said last time is not said again
  (let [starting (r/atom false)]
    (fn [{:keys [gid target pred start heading empty]}]
      (let [cs (filter pred (:conversations (of-graph gid)))
            open (filter #(= "open" (:status %)) cs)
            done (remove #(= "open" (:status %)) cs)
            ro? (mute?)]
        [:div.conversations
         (when (seq cs) [:h3 [icons/icon :chat] (t (or heading :ui/conv-heading) {"{n}" (count open)})])
         (when (and empty (empty? cs)) [:p.muted.conv-empty empty])
         (for [c (sort-by :changed > open)] ^{:key (:id c)} [row gid c])
         (when (seq done)
           [:details.conv-done
            [:summary (t :ui/conv-resolved-n {"{n}" (count done)})]
            (for [c (sort-by :changed > done)] ^{:key (:id c)} [row gid c])])
         (cond
           ro? (when (empty? cs) [:p.muted.conv-read-only (t :ui/conv-viewer-read-only)])
           @starting
           [:div.conv-new-form
            [composer {:gid gid :label (t :ui/conv-start)
                       :send! (fn [text ms] (p/then (start! gid target text {:mentions ms}) #(reset! starting false)))}]
            [:button.conv-cancel {:on-click #(reset! starting false)} (t :ui/cancel)]]
           :else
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

(defn case-title
  "Case `c` ({:id :title :raw? :process-title :process-i18n :entity-title
   :started}, the server's) as a reader names it: Flow names a case only
   «<process> <id>» — then «<process> · <the entity's title>» for an
   entity's case, else «<process> · <the day it started>»; a real title as
   it is. The id only on hover (the caller's `:title`)."
  [{:keys [id title raw? entity-title started] :as c}]
  (let [pt (profile/shown {:title (:process-title c) :i18n (:process-i18n c)} :title)
        day (when started (let [d (js/Date. started)] (when-not (js/isNaN (.getTime d)) (.toLocaleDateString d (name @i18n/locale) #js {:day "numeric" :month "short" :year "numeric"}))))]
    (cond (and pt entity-title) (str pt " · " entity-title)
          (and pt raw?) (if day (str pt " · " day) (str pt " · " id))
          :else (or title id))))

(defn- task-due
  "A card's deadline from now — «due in 58 minutes», said to be overdue once past —, the date on hover."
  [deadline]
  (let [d (js/Date. deadline) ms (.getTime d) late? (< ms (js/Date.now))]
    (when-not (js/isNaN ms)
      [:time.task-due {:class (when late? "late") :date-time (.toISOString d) :title (when-said deadline)}
       (t (if late? :ui/task-late :ui/task-due) {"{when}" (i18n/relative ms)})])))

(defn task-card
  "One open task card: its title, graph and deadline, its form (the fields
   of its type, only when its client takes the values — at its own edge;
   walked in pages when its type has a wizard, the outcomes on its Review),
   a button per outcome, why a decision was refused. An outcome that ENDS its
   case (`:ends`, the server's processes/with-case) asks to be confirmed in
   the card first; a case's card links to its case page. `opts` {:here? —
   shown on its case page: no graph, deadline or case link (the page says
   them); :on-decided (fn []) after a decision is answered; :words {outcome
   label} — the outcomes' words when its form names none (processes/outcome-words)}.
   A case's card names the case (not its graph), its deadline from now, a
   few of its fields (`:summary`, the server's) and the AI's advice when a
   step gave one — advice, the person decides. What the form holds is judged
   before anything is sent: a required field empty, or a text its field did
   not take, is named, and the card stays."
  [_ _ & _]
  (let [whole (r/atom {:kind nil :title "" :props {} :links {}}) confirming (r/atom nil) tried? (r/atom false)]
    (fn [{:keys [id title deadline fields outcomes graph conversation decide-url upload-url client wizard ends] :as c} graph-name & [{:keys [here? on-decided words]}]]
      (let [busy? (contains? @task-busy id)
            ;; the buttons ARE the decision: the type's own `outcome` field is no input
            ;; beside them (a select said one thing, a button another) — its labels name them
            of (when (seq outcomes) (some #(when (= "outcome" (last (str/split (str (:name %)) #"/"))) %) fields))
            fields (if of (vec (remove #{of} fields)) fields)
            ;; an outcome's words: its form's, else the caller's, else the case's ontology's (the server's), else its id in words
            word #(let [l (fields/label (:labels of) %) cl (fields/label (get-in c [:case :labels]) %)]
                    (cond (not= l (str %)) l (get words (str %)) (get words (str %)) (not= cl (str %)) cl :else (fields/humanize %)))
            decide! (fn [o vs] (reset! confirming nil)
                      (p/then (decide-task! c o (cond-> vs of (assoc (:name of) o))) #(when on-decided (on-decided))))
            wizard? (and decide-url (seq fields) (seq wizard))
            flat? (and decide-url (seq fields) (not wizard?))
            stops #(when flat? (not-empty (wizard-card/page-problems nil nil {:fields fields} @whole)))
            ;; the flat form's outcome: its values as they stand at the press, or what stops them
            press! (fn [f] (fields/commit-typed!)
                     (if (stops) (do (reset! confirming nil) (reset! tried? true)) (f (:props @whole))))
            probs (when @tried? (stops))
            ends (set ends)
            sure @confirming]
        [:li.task-card {:data-id id}
         [:div.task-head
          [:b.task-title title]
          (when-not here?
            [:span.task-meta.muted
             ;; a case's card names its case, a link to its page; another its graph
             (if-let [cc (and (:title (:case c)) (store/flow?) (:case c))]
               [:a.task-case {:href (str "#/g/" (js/encodeURIComponent (:graph cc)) "/case/" (js/encodeURIComponent (:id cc))) :title (:id cc)} (case-title cc)]
               (graph-name graph))
             ;; E9: it reached the person through someone they stand in for
             (when-let [f (:for c)] [:span.task-for " · " (t :ui/task-for {"{name}" (:name f)})])])
          (when (and deadline (not here?)) [task-due deadline])]
         (when (and here? (:for c)) [:span.task-meta.muted.task-for (t :ui/task-for {"{name}" (:name (:for c))})])
         ;; the case at a glance: a few of its fields by their labels (its page shows them all)
         (when-let [sm (and (not here?) (seq (:summary (:case c))))]
           [:dl.task-summary
            (for [{:keys [field value]} sm]
              ^{:key (:name field)} [:div.task-fact [:dt (fields/field-label field)] [:dd (fields/shown-text (:id (:case c)) field value)]])])
         ;; what an AI step advised: said as advice — the decision is the person's
         (when-let [a (:advice (:case c))]
           [:p.task-advice [icons/icon :spark] [:span (t :ui/task-advice {"{o}" (word a)})]])
         ;; its form type's WIZARD (loretile.wizard-card): its pages, an outcome per button on Review
         ;; ponytail: an ending outcome asks no confirmation on a wizard's Review (its submit is the wizard's)
         (when wizard?
           [wizard-card/card {:st whole :pages wizard :kind (some-> (:form c) keyword) :graph graph :fields fields :all-fields fields
                              :draft (str "task " id)
                              :upload (when upload-url {:client client :url upload-url :headers {"x-card" id}})
                              :submits (vec (for [o outcomes]
                                              {:label (word o) :attrs {:class "task-outcome" :data-outcome o}
                                               :on-submit (fn [it] (decide! o (:props it)) true)}))}])
         (when flat?
           [fields/held fields whole [] (:fields probs)
            ;; a file field's file goes to the client's upload door, named by the card
            {:scope [::task id] :upload (when upload-url {:client client :url upload-url :headers {"x-card" id}})}])
         (when probs [:p.conv-error.task-stops {:role "alert"} (fields/stops-line fields probs)])
         (if sure
           ;; an outcome that ends the case: said, and confirmed here — never window.confirm
           [:div.task-confirm {:role "alertdialog" :aria-label (word sure)}
            [:p (t :ui/task-confirm-end {"{outcome}" (word sure)})]
            [:div.row.task-outcomes
             [final/button :button.btn.primary.task-confirm-yes {:data-outcome sure :disabled busy? :on-click #(press! (fn [vs] (decide! sure vs)))} (t :ui/confirm)]
             [:button.btn.task-confirm-back {:on-click #(reset! confirming nil)} (t :ui/confirm-back)]]]
           [:div.row.task-outcomes
            (when-not wizard?
              (for [o outcomes]
                ^{:key o} [final/button :button.task-outcome {:data-outcome o :disabled busy? :class (when (ends o) "ends")
                                                               :on-click #(press! (fn [vs] (if (ends o) (reset! confirming o) (decide! o vs))))} (word o)]))
            (when (and (:case c) (not here?) (store/flow?))
              [:a.task-case-link {:href (str "#/g/" (js/encodeURIComponent (get-in c [:case :graph])) "/case/" (js/encodeURIComponent (get-in c [:case :id])))}
               (t :ui/task-open-case)])
            (when conversation
              [:button.task-open-conv {:on-click #(go-id! graph conversation)} (t :ui/task-open-conv)])])
         (when-let [e (:why (get @task-errors id))] [:p.conv-error.task-error {:role "alert"} e])]))))

(defn- tasks-section
  "«My tasks»: the open cards the person may decide, by deadline — absent
   while there are none. A refused decision's card that has left the list
   (expired, decided by someone else) still says why, under the heading."
  [graph-name]
  (let [ts @tasks
        here (set (map :id ts))
        gone (remove (comp here key) @task-errors)]
    (when (or (seq ts) (seq gone))
      [:section.tasks
       [:h3 (t :ui/tasks-heading {"{n}" (str (count ts) (when @tasks-more "+"))})]
       (when @tasks-more [:p.muted.tasks-more (t :ui/tasks-more {"{n}" (count ts)})])
       (for [[id {:keys [title why]}] gone] ^{:key id} [:p.conv-error.task-error {:role "alert"} title ": " why])
       [:ul.task-cards
        (for [c ts] ^{:key (:id c)} [task-card c graph-name])]])))

(defn page
  "#/conversations — the person's own view of every graph's conversations:
   «Mentioned» (they are @mentioned), «Mine» (they started it or wrote in
   it), «Open», «Resolved», «All»; the first «Mentioned» when one of those is
   open, else «Open»; a search. Each card says what it is on, its graph
   (another than the open one), its first message («Mentioned»: the latest
   that mentions the person, with who wrote it), last activity, how many
   messages, open or resolved, a dot when new; a tap — `open!` — takes it
   to its entity. The examples' (a demo's read-only original) are left out
   unless the person wrote in them."
  [_]
  (let [tab (r/atom nil) q (r/atom "") shown (r/atom nil) seq-n (atom 0) timer (atom nil)
        load! (fn []
                (let [me (:id (identity/current)) n (swap! seq-n inc)
                      body (cond-> (case @tab :mentioned {:mentioned me} :mine {:mine me} :open {:status "open"} :resolved {:status "resolved"} {})
                             (not (str/blank? @q)) (assoc :q (str/trim @q)))
                      wrote? (fn [{:keys [opened messages]}] (or (= me (:by opened)) (some #(= me (:author %)) messages)))]
                  (-> (across! body)
                      (p/then #(when (= n @seq-n)
                                 (reset! shown (vec (remove (fn [c] (and (store/demo-original? (:graph c)) (not (wrote? c))))
                                                            (:conversations %))))))
                      (p/catch (fn [_] nil)))))]
    (refresh-mine!)
    (refresh-tasks!)
    ;; first: «Mentioned» when it holds an open one, else «Open»
    (-> (across! {:mentioned (:id (identity/current)) :status "open"})
        (p/then #(when (nil? @tab) (reset! tab (if (seq (:conversations %)) :mentioned :open)) (load!)))
        (p/catch #(do (reset! tab :open) (load!))))
    (fn [{:keys [graph-name open!]}]
      ;; read once at the top: a deref inside a lazy `for` never re-renders
      (let [on @tab ms @mine cur @store/current me (:id (identity/current))
            mentions-me? (fn [m] (some #{me} (:mentions m)))]
      [:div.page.conv-page
       [:h2 [icons/icon :chat] (t :ui/conversations)]
       [tasks-section graph-name]
       [:div.conv-tabs {:role "tablist"}
        (doall
         (for [[k label] tabs]
          ^{:key k}
          [:button.conv-tab {:role "tab" :class (str (name k) (when (= k on) " on")) :aria-selected (= k on)
                             :on-click #(do (reset! tab k) (load!))}
           (t label)
           (when-let [n (case k
                          :mentioned (count (filter #(and (new? %) (some mentions-me? (:messages %))) ms))
                          :mine (count (filter #(and (new? %) (some (fn [m] (= me (:author m))) (:messages %))) ms))
                          nil)]
             (when (pos? n) [:span.conv-badge n]))]))]
       [:input.conv-search {:type "search" :placeholder (t :ui/conv-search) :default-value ""
                            ;; a pause before asking: a query is embedded for its meaning, not every keystroke
                            :on-change #(do (reset! q (.. % -target -value)) (js/clearTimeout @timer) (reset! timer (js/setTimeout load! 250)))}]
       (let [cs @shown]
         (cond
           (nil? cs) [:p.muted "…"]
           (empty? cs) [:p.muted.conv-none (t :ui/conv-none)]
           :else
           [:ul.conv-cards
            (doall
             (for [{:keys [id graph messages status changed] :as c} cs
                   ;; «Mentioned»: the latest message that mentions the person, and who wrote it
                   :let [said (when (= :mentioned on) (last (filter mentions-me? messages)))]]
              ^{:key id}
              [:li.conv-card {:class status :data-id id}
               [:button.conv-card-open {:on-click #(do (swap! opened conj id) (reset! scroll-to id) (seen! c) (open! c))}
                [:span.conv-card-about (when (new? c) [:span.conv-new {:title (t :ui/conv-new) :aria-label (t :ui/conv-new)}]) (about c)]
                (when (not= graph cur) [:span.conv-card-graph (graph-name graph)])
                (if said
                  [:span.conv-card-first [:b.conv-card-who (who said)] ": " (clip (text-of said) 200)]
                  [:span.conv-card-first (clip (text-of (first messages)) 200)])
                ;; a search's hit: why it was found, the message that matched best
                (when-let [{:keys [why words message]} (:match c)]
                  [:span.conv-card-why
                   (if (= "meaning" why) (t :ui/conv-why-meaning) (t :ui/conv-why-words {"{words}" (str/join ", " words)}))
                   (when (and message (not= (:id message) (:id (first messages))))
                     [:q.conv-card-quote (str (:name message) ": " (clip (:text message) 160))])])
                [:span.conv-card-meta.muted
                 (t (if (= "open" status) :ui/conv-open :ui/conv-resolved)) " · " [icons/icon :chat] (count messages)
                 " · " (when-said changed)]]]))]))]))))

(defn waiting-page
  "#/waiting — «Waiting for me»: a plain list of what waits for the person's
   decision or answer in any graph (loretile.server.waiting), a deadline
   first, then the longest waiting. Nothing is decided here: a row leads to
   where it is — a case's task to its page, any other to its conversation, a
   release to its graph's list (`open-release!`)."
  [_]
  (refresh-waiting!)
  (fn [{:keys [graph-name open-release!]}]
    (let [{:keys [rows more error]} @waiting
          go! (fn [{:keys [kind id graph version conversation] nid :case}]
                (cond (= "release" kind) (open-release! graph version)
                      (and nid (store/flow?)) (set! js/location.hash (str "#/g/" (js/encodeURIComponent graph) "/case/" (js/encodeURIComponent nid)))
                      :else (do (reset! task-to id) (refresh-tasks!) (go-id! graph conversation))))]
      [:div.page.conv-page.waiting-page
       [:h2 [icons/icon :inbox] (t :ui/waiting)]
       [:p.muted (t :ui/waiting-rule)]
       (cond
         (seq rows)
         [:<>
          [:ul.conv-cards
           (for [{:keys [kind id graph version title at due] :as x} rows
                 :let [[icon label] (case kind "task" [:check-circle :ui/waiting-task] "release" [:graphs :ui/waiting-release] [:chat :ui/waiting-conversation])]]
             ^{:key (str kind id)}
             [:li.conv-card {:data-kind kind :data-id id}
              [:button.conv-card-open {:on-click #(go! x)}
               [:span.conv-card-meta [icons/icon icon] (t label)]
               [:span.conv-card-about (case kind "release" (str (graph-name graph) " · " version) "task" title (about x))]
               (when-not (= "release" kind) [:span.conv-card-graph (graph-name graph)])
               [:span.waiting-facts
                (when-let [n (not-empty (who x))] [:span n])
                [:time {:title (when-said at)} (i18n/relative at)]
                (when-let [n (:for x)] [:span.task-for (t :ui/task-for {"{name}" n})])
                (when due [task-due due])]]])]
          (when more [:p.muted.waiting-more (t :ui/waiting-more {"{n}" (count rows)})])]
         error [:p.conv-error {:role "alert"} (t :ui/home-error {"{why}" error})]
         rows [:p.muted.waiting-none (t :ui/waiting-none)]
         :else [:p.muted "…"])])))
