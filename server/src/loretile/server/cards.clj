(ns loretile.server.cards
  "TASK CARDS a client posts and a person decides (wiki/Cards.md — Flow's
   E5), beside the conversations in their own database (E19).

   THE DOOR, `POST /api/cards {op …}` (`api`): a NAMED CLIENT's (its [:api
   :clients] token; open as /api/patch is while no token is set and no
   sign-in is on). Every request carries `id`, the client's COMMAND ID, and
   may carry `on-behalf-of` (a person's id the client vouches for), `via`
   and `external-id`. start, post, decide and withdraw are IDEMPOTENT by it
   (`once`): the same id with the same body answers the first answer again,
   with another body `409 id-reused`; the answer is recorded in the SAME
   transaction as what the command wrote, so a retry after a crash finds
   either both or neither. `get` reads the card as it is now (a read is
   idempotent by itself: nothing recorded).

   THE CLAIM (`claim!`): decide and withdraw are one conditional UPDATE of
   the card's row (`status='open'`) inside one transaction of the
   conversation database, `claimed-at` the core's clock — two claims at once,
   or a claim and a withdraw, give exactly one winner; the loser's `409`
   names the decider and the decision (the winning command's id).

   ROLES: with a sign-in mode on, a decide's person must have signed in
   (`people/roles-of`, their groups as of then) and hold one of the card's
   roles (none listed: anyone); with sign-in off there are no verified
   people, so roles are NOT checked (documented) — exclusions always are.

   DELEGATION (E9, sign-in on): while a person is absent (people/delegators,
   one hop) their delegate also gets the cards the ABSENT person's roles meet,
   whose roles the delegate HOLDS themself too (a stand-in never gains a
   role: they cover an inbox), and that do not exclude them — in the inbox («for <name>», `:for`) and the
   stamp — and may decide one through them: the delegate never excluded
   themselves, the route refused when the card excludes the delegator. The
   card records whom it was decided for (`decided_for`).

   ACTING (wiki/Sign-In.md § 3c): a decide may carry `acting`, the role the
   person narrowed themself to in the app (their E18 ticket's `acting`) — the
   claim reads their roles as `people/*acting*` leaves them: narrowing only, a
   role they do not hold is ignored.

   RESOLVE: a client resolves a conversation it STARTED (its `start` command's
   answer, or a phase its `post` began) — and every later phase still open —
   idempotent by the command id; one resolved already answers 200 unchanged.

   THE INBOX (`inbox`, `stamp`): open cards whose roles meet the person's and
   that do not exclude them, by deadline — through `card_roles`' index and
   the (status, deadline) index, never by loading conversations."
  (:require [clojure.data.json :as json]
            [clojure.string :as str]
            [loretile.fold :as fold]
            [loretile.profile :as profile]
            [loretile.schema :as schema]
            [loretile.typing :as typing]
            [loretile.wizard :as wizard]
            [loretile.server.config :as config]
            [loretile.server.conversation-store :as cs]
            [loretile.server.conversations :as conv]
            [loretile.server.graphs :as graphs]
            [loretile.server.log :refer [passed-over]]
            [loretile.server.people :as people])
  (:import (java.security MessageDigest)
           (java.nio.charset StandardCharsets)))

(def ^:private q cs/rows)
(def ^:private x! cs/exec!)
(defn- w [x] (typing/json-str x :escape-unicode false))
(defn- r [s] (when s (json/read-str s :key-fn keyword)))
(defn- now [] (System/currentTimeMillis))
(defn- new-id [] (subs (str/replace (str (random-uuid)) "-" "") 0 12))
(defn- refused [why] [400 {:error why}])

(defn- sha256 [^String s]
  (format "%064x" (BigInteger. 1 (.digest (MessageDigest/getInstance "SHA-256") (.getBytes s StandardCharsets/UTF_8)))))

(defn- canonical "`x` with every map's keys sorted (as strings): key order never changes a hash." [x]
  (cond (map? x) (into (sorted-map) (map (fn [[k v]] [(if (keyword? k) (subs (str k) 1) (str k)) (canonical v)])) x)
        (sequential? x) (mapv canonical x)
        :else x))

(defn body-hash "A request body's hash — its keys in any order." [b] (sha256 (pr-str (canonical b))))

;; --- a client's command, once ------------------------------------------------------------

(defn- once
  "Command `id` of `client` with body `b`: its recorded answer when the same
   body came before, `409 id-reused` for another body, else `(f)` → [status
   body], recorded when 2xx — f's writes and the record in ONE transaction;
   `graph` the one it acts on (its record goes with the graph, cs/forget-graph!).
   `f` reads no graph (cs/transact!): what it needs of one is read before."
  [client id b f & [graph]]
  (let [h (body-hash b)]
    (cs/transact!
     (fn []
       (if-let [[was st ans] (first (q "SELECT hash, status, answer FROM commands WHERE client=? AND id=?" client id))]
         (if (= was h)
           [st (r ans)]
           [409 {:error "id-reused" :id id :text (str "command " id " was sent before with another body")}])
         (let [[st body :as res] (f)]
           (when (<= 200 st 299)
             (x! "INSERT INTO commands (client, id, hash, status, answer, at, graph) VALUES (?,?,?,?,?,?,?)" client id h st (w body) (now) graph))
           res))))))

;; --- cards as stored ---------------------------------------------------------------------

(def ^:private card-cols
  "id, conversation, graph, message, status, title, form, outcomes, roles, exclude, deadline, decidable_until,
   context_ref, decider, decider_name, decision, outcome, claimed_at, values_ref, reason, client, via, external_id, created, changed, decided_for")

(defn- ->card [[id conv graph msg status title form outs roles excl dl until ctx who nm dec out at vref why client via ext created changed dfor]]
  (cond-> {:id id :conversation conv :graph graph :message msg :status status :title title
           :outcomes (r outs) :roles (r roles) :exclude (r excl) :client client :created created :changed changed}
    form (assoc :form form) dl (assoc :deadline dl) until (assoc :decidable-until until) ctx (assoc :context-ref ctx)
    who (assoc :decided-by who :decider-name nm :decision dec :claimed-at at)
    out (assoc :outcome out) vref (assoc :values-ref vref) why (assoc :reason why)
    via (assoc :via via) ext (assoc :external-id ext) dfor (assoc :decided-for dfor)))

(defn card-of "Card `id` as stored, or nil." [id]
  (some-> (first (q (str "SELECT " card-cols " FROM cards WHERE id=?") (str id))) ->card))

(defn- until-of "The last moment card `c` may be claimed: its decidable-until, else its deadline." [c]
  (or (:decidable-until c) (:deadline c)))

(defn- ids-problem [k v n]
  (when (and (some? v) (not (and (sequential? v) (<= (count v) n) (every? #(and (string? %) (<= 1 (count %) 100)) v))))
    (str (name k) ": at most " n " names, each 1–100 characters")))

(defn- card-problem
  "Why task card `c` cannot be posted to graph `gid`, or nil."
  [gid {:keys [title form outcomes roles exclude deadline decidable-until context-ref] :as c}]
  (cond
    (not (map? c)) "card: {task title form? outcomes roles? exclude? deadline? decidable-until? context-ref?}"
    (not (and (string? title) (<= 1 (count (str/trim title)) 300))) "card title: 1–300 characters"
    (not (and (sequential? outcomes) (<= 1 (count outcomes) 20) (every? #(and (string? %) (<= 1 (count %) 100)) outcomes)
              (apply distinct? outcomes)))
    "card outcomes: 1–20 distinct names, each 1–100 characters"
    (ids-problem :roles roles 50) (ids-problem :roles roles 50)
    (ids-problem :exclude exclude 500) (ids-problem :exclude exclude 500)
    (and (some? deadline) (not (integer? deadline))) "card deadline: epoch milliseconds"
    (and (some? decidable-until) (not (integer? decidable-until))) "card decidable-until: epoch milliseconds"
    (and (some? context-ref) (not (and (string? context-ref) (<= (count context-ref) 500)))) "card context-ref: at most 500 characters"
    (and (some? form) (not (and (string? form) (profile/node-type-of (fold/profile (graphs/heads gid)) (keyword form)))))
    (str "card form: a type of graph " gid "'s ontology")))

(defn- insert-card!
  "Card `c` (command `id`) of message `mid` in conversation `cid` stored, its roles indexed."
  [id cid gid mid client via ext {:keys [title form outcomes roles exclude deadline decidable-until context-ref]}]
  (let [t (now)]
    (x! (str "INSERT INTO cards (" card-cols ") VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)")
        id cid gid mid "open" (str/trim title) form (w (vec outcomes)) (w (vec roles)) (w (vec (distinct exclude)))
        deadline decidable-until context-ref nil nil nil nil nil nil nil client via ext t t nil)
    (doseq [role (or (seq (distinct (map str/lower-case roles))) [""])]
      (x! "INSERT OR IGNORE INTO card_roles (role, card) VALUES (?,?)" role id))))

;; --- conversations through the door ---------------------------------------------------------

(defn- latest-phase
  "Conversation `cid`'s latest PHASE: itself, or the newest conversation its
   chain of `prev` links reaches."
  [cid]
  (loop [c cid n 0]
    (if-let [nxt (when (< n 1000) (ffirst (q "SELECT id FROM conversations WHERE prev=? LIMIT 1" c)))]
      (recur nxt (inc n))
      c)))

(defn- summary "What the door answers of conversation `id`." [id]
  (when-let [[gid target status k prev n] (first (q "SELECT graph, target, status, key, prev, json_array_length(messages) FROM conversations WHERE id=?" id))]
    (cond-> {:id id :graph gid :target (r target) :status status :messages n}
      k (assoc :key k) prev (assoc :prev prev))))

(defn- insert-conversation!
  "A new open conversation of `gid` on `target`, its messages `ms` → its id."
  [gid target author ms k prev]
  (let [id (new-id) t (now)]
    (x! "INSERT INTO conversations (id, graph, target, status, opened, resolved, messages, changed, key, prev) VALUES (?,?,?,?,?,?,?,?,?,?)"
        id gid (w target) "open" (w {:by (:id author) :name (:name author) :at t}) nil (w (vec ms)) t k prev)
    id))

(defn- start!
  "op start {graph target title key? messages?} → {conversation}: a
   conversation on `target` (a node: a case), its first message `title` (or
   `messages` [{text}]) by `author`; `key` unique per graph — the one started
   under it answers (`existing` true)."
  [client author {:keys [id graph target title key messages via external-id] :as b}]
  (let [t (conv/target-of target)
        k (conv/key-of key)
        texts (if (sequential? messages) (vec (keep #(when (map? %) (:text %)) (take 40 messages))) [title])]
    (or (some-> (or (when (empty? texts) "messages: [{text}]") (some conv/text-problem texts)) refused)
        (when-not (graphs/exists? graph) [404 {:error (str "no graph " graph)}])
        (some-> (conv/target-problem graph t) refused)
        (let [made (volatile! nil)
              res (conv/writing
                   (fn []
                     (let [full? (conv/full-graph? graph)   ; reads the graph: before `once`, never in it
                           res (once client id b
                                     (fn []
                                       (if-let [c (when k (conv/keyed graph k))]
                                         [200 {:conversation (assoc (summary (:id c)) :existing true)}]
                                         (if full?
                                           [409 {:error (str "at most " conv/max-per-graph " conversations per graph")}]
                                           (let [ms (map-indexed (fn [i text] (conv/message author text (if (zero? i) (cond-> {:command id} k (assoc :key k) via (assoc :via via) external-id (assoc :external-id external-id)) {})))
                                                                 texts)
                                                 cid (insert-conversation! graph t author ms k nil)]
                                             (vreset! made cid)
                                             [200 {:conversation (summary cid)}]))))
                                     graph)]
                       (some->> @made (conv/reindex! graph))
                       res)))]
          res))))

(defn- mirrored
  "The message of conversation `cid` that came `via` a channel with
   `external-id` already (a mirror never duplicates), or nil."
  [cid via ext]
  (some-> (ffirst (q "SELECT j.value FROM conversations c, json_each(c.messages) j
                      WHERE c.id=? AND json_extract(j.value, '$.external-id')=? AND coalesce(json_extract(j.value, '$.via'), '')=?"
                     cid ext (str via)))
          r))

(defn- post!
  "op post {conversation text? card?} → {message conversation card?}: a
   message — or a TASK CARD (`card`: its id the command id) — into
   conversation `conversation`, or into its latest phase; one at its
   `max-messages` starts the next PHASE, a new conversation on the same
   target linked by `prev`."
  [client author {:keys [id conversation text card via external-id] :as b}]
  (let [cid (some-> conversation str)
        row (when cid (first (q "SELECT graph FROM conversations WHERE id=?" cid)))
        gid (first row)
        text (or text (:title card))]
    (or (when-not row [404 {:error (str "no conversation " conversation)}])
        (when (and (:graph b) (not= gid (:graph b))) [404 {:error (str "no conversation " conversation " in " (:graph b))}])
        (some-> (conv/text-problem text) refused)
        (some-> (when (some? card) (card-problem gid card)) refused)
        (let [made (volatile! nil)]
          (conv/writing
           (fn []
             (let [full? (conv/full-graph? gid)   ; reads the graph: before `once`, never in it
                   res (once client id b
                             (fn []
                               (let [at (latest-phase cid)
                                     seen (when (seq (str external-id)) (mirrored at (str via) (str external-id)))]
                                 (cond
                                   seen [200 {:message seen :conversation at}]
                                   (and card (card-of id)) [409 {:error "id-reused" :id id :text (str "a card " id " exists already")}]
                                   :else
                                   (let [m (conv/message author text (cond-> {:command id} card (assoc :card id) via (assoc :via via)
                                                                       external-id (assoc :external-id external-id)))
                                         n (ffirst (q "SELECT json_array_length(messages) FROM conversations WHERE id=?" at))
                                         to (if (< n conv/max-messages)
                                              (do (x! "UPDATE conversations SET messages=json_insert(messages, '$[#]', json(?)), changed=? WHERE id=?" (w m) (now) at)
                                                  at)
                                              (when-not full?
                                                (let [target (ffirst (q "SELECT target FROM conversations WHERE id=?" at))]
                                                  (insert-conversation! gid (r target) author [m] nil at))))]
                                     (if-not to
                                       [409 {:error (str "at most " conv/max-per-graph " conversations per graph")}]
                                       (do (when card (insert-card! id to gid (:id m) client via external-id card))
                                           (vreset! made to)
                                           [200 (cond-> {:message m :conversation to} (not= to at) (assoc :phase-of at)
                                                  card (assoc :card (card-of id)))]))))))
                             gid)]
               (some->> @made (conv/reindex! gid))
               res)))))))

;; --- the claim ---------------------------------------------------------------------------

(defn- taken "A claim's 409 for card `c`, decided or withdrawn already: who, and the decision." [c]
  [409 {:error (str "card " (:id c) " is " (:status c) " already") :status (:status c)
        :decided-by (:decided-by c) :decider-name (:decider-name c) :decision (:decision c)
        :outcome (:outcome c) :claimed-at (:claimed-at c) :decided-for (:decided-for c)}])

(defn- roles-problem
  "Why `person` (their `roles`, or nil: never signed in) may not decide card
   `c` when roles are checked, or nil."
  [c roles]
  (let [want (set (map str/lower-case (:roles c)))]
    (cond (nil? roles) "not-allowed: this person has never signed in here, so their roles are unknown"
          (and (seq want) (not-any? want (map str/lower-case roles)))
          (str "not-allowed: decided by " (str/join ", " (:roles c))))))

(defn- excluded? [c id] (boolean (some #{id} (:exclude c))))

(defn- claim!
  "Card `card-id` claimed by command `cmd`: `status` decided (with `outcome`
   by `person`) or withdrawn — inside the caller's transaction (`once`), one
   conditional UPDATE, the core's clock → [status body]. `roles` the
   person's (nil: unknown) when `check-roles?`; `delegators` [{:id :roles}]
   those absent whom the person stands in for — tried when their own roles
   in force do not suffice, and only for a card whose roles the person HOLDS
   themself too (`held`, never narrowed): a stand-in covers an inbox, never
   gains a role."
  [cmd card-id status {:keys [person outcome values-ref reason roles held check-roles? via delegators]}]
  (let [c (card-of card-id)
        t (now)
        own? (not (and (= "decided" status) check-roles? c (roles-problem c roles)))
        covered (when-not own? (filter #(nil? (roles-problem c (:roles %))) delegators))
        fits (when (and c (nil? (roles-problem c held))) covered)
        stand-in (when-not own? (first (remove #(excluded? c (:id %)) fits)))]
    (cond
      (nil? c) [404 {:error (str "no card " card-id)}]
      (#{"decided" "withdrawn"} (:status c)) (taken c)
      (and (= "decided" status) (or (= "expired" (:status c)) (some-> (until-of c) (< t))))
      (do (x! "UPDATE cards SET status='expired', changed=? WHERE id=? AND status='open'" t card-id)
          [409 {:error "expired" :deadline (until-of c)}])
      (and (= "decided" status) (seq (:outcomes c)) (not (some #{outcome} (:outcomes c))))
      (refused (str "outcome: one of " (str/join ", " (:outcomes c))))
      (and (= "decided" status) (excluded? c (:id person))) [403 {:error "excluded: this person may not decide this card"}]
      (and (not own?) (nil? stand-in) (seq fits))
      [403 {:error "excluded: the person this one stands in for may not decide this card"}]
      (and (not own?) (seq covered) (empty? fits))
      [403 {:error (str "not-allowed: a stand-in decides only cards whose roles they hold themselves — decided by " (str/join ", " (:roles c)))}]
      (and (not own?) (nil? stand-in)) [403 {:error (roles-problem c roles)}]
      :else
      (let [n (x! "UPDATE cards SET status=?, decider=?, decider_name=?, decision=?, outcome=?, claimed_at=?, values_ref=?, reason=?, changed=?,
                   via=coalesce(?, via), decided_for=? WHERE id=? AND status IN ('open', 'expired')"
                  status (:id person) (:name person) cmd outcome t values-ref reason t via (:id stand-in) card-id)]
        (if (= 1 n)
          (if (= "decided" status)
            [200 {:decision (cond-> {:card card-id :id cmd :outcome outcome :decided-by (:id person) :claimed-at t} stand-in (assoc :for (:id stand-in)))
                  :claimed-at t}]
            [200 {:withdrawn {:card card-id :id cmd :by (:id person) :reason reason :claimed-at t} :claimed-at t}])
          (taken (card-of card-id)))))))

(defn- delegators-of
  "Whom person `id` stands in for now, each with their roles (E9, one hop)."
  [id]
  (mapv #(assoc % :roles (vec (or (people/roles-of (:id %)) []))) (people/delegators id)))

(defn- name-of "Person `id`'s name as known here (`people`), else the id." [id]
  (or (not-empty (str (:name (people/person id)))) id))

(defn decide!
  "A decision of card `card` (`outcome`, `values-ref`) by `person` {id name
   roles?} as command `id` of `client` → [status body], idempotent (`once`).
   `check-roles?`: a sign-in mode is on — roles from `people` as of the
   person's last sign-in."
  [client person {:keys [id card outcome values-ref via] :as b} check-roles?]
  (cond
    (not (map? person)) (refused "on-behalf-of: the person who decides")
    (conv/author-problem person) (refused (conv/author-problem person))
    (not (string? outcome)) (refused "outcome: what was decided")
    (and (some? values-ref) (not (and (string? values-ref) (re-matches #"v-[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}" values-ref))))
    (refused "values-ref: a vault reference, v-<uuid>")
    :else (let [roles (when check-roles? (people/roles-of (:id person)))   ; read before the claim's lock
                held (when check-roles? (people/held-roles (:id person)))
                ds (when check-roles? (delegators-of (:id person)))]
            (once client id b #(claim! id (str card) "decided" {:person person :outcome outcome :values-ref values-ref
                                                                :roles roles :held held :check-roles? check-roles? :via via :delegators ds})
                  (:graph (card-of card))))))

(defn- started-by?
  "Did `client` start conversation `cid` — its first message carries a
   command of `client`'s (a `start`, or the `post` that began this phase)
   whose answer names `cid`?"
  [client cid]
  (some? (ffirst (q "SELECT 1 FROM conversations c JOIN commands m ON m.client=? AND m.id=json_extract(c.messages, '$[0].command')
                     WHERE c.id=? AND coalesce(json_extract(m.answer, '$.conversation.id'), json_extract(m.answer, '$.conversation'))=c.id"
                    client cid))))

(defn- resolve!
  "op resolve {conversation note?} → {conversation}: the conversation `client`
   started resolved by `author` (conv/resolve!), and each later phase still
   open; one resolved already answers unchanged."
  [client author {:keys [id conversation note] :as b}]
  (let [cid (some-> conversation str)
        gid (when cid (ffirst (q "SELECT graph FROM conversations WHERE id=?" cid)))]
    (cond
      (nil? gid) [404 {:error (str "no conversation " conversation)}]
      (and (:graph b) (not= gid (:graph b))) [404 {:error (str "no conversation " conversation " in " (:graph b))}]
      (and (some? note) (conv/text-problem note)) (refused (conv/text-problem note))
      (not (started-by? client cid)) [403 {:error (str "not-allowed: conversation " cid " was started by another client")}]
      :else
      ;; conv/resolve! re-indexes in a transaction of its own, so it runs BEFORE `once` records
      ;; the answer — a crash between leaves it resolved, and the retry answers 200 unchanged
      (conv/writing
       (fn []
         (or (when-not (seq (q "SELECT 1 FROM commands WHERE client=? AND id=?" client id))
               (let [chain (loop [c cid out [cid]]
                             (if-let [nxt (when (< (count out) 1000) (ffirst (q "SELECT id FROM conversations WHERE prev=? LIMIT 1" c)))]
                               (recur nxt (conj out nxt))
                               out))]
                 (some (fn [c] (when (= "open" (ffirst (q "SELECT status FROM conversations WHERE id=?" c)))
                                 (let [[st body] (conv/resolve! gid {:id c :author author :note note})]
                                   (when-not (= 200 st) [st body]))))
                       chain)))
             (once client id b (fn [] [200 {:conversation (summary cid)}]) gid)))))))

(defn- withdraw!
  "op withdraw {card reason} — itself a claim: refused once decided."
  [client person {:keys [id card reason] :as b}]
  (if (not (and (string? reason) (<= 1 (count reason) 1000)))
    (refused "reason: why it is withdrawn (1–1000 characters)")
    (once client id b #(claim! id (str card) "withdrawn" {:person person :reason reason}) (:graph (card-of card)))))

;; --- the door ----------------------------------------------------------------------------

(defn graph-of
  "The graph a door request `b` ACTS on, for the access check
   (main/cards-api!), read as its op reads it (`api`): start's :graph, the
   conversation's of a post or a resolve, else the card's — never another
   the body names beside it (a card of the client's own graph beside a start
   in someone else's passed the check, 2026-12-25). nil when unknown."
  [{:keys [op graph conversation card]}]
  (case (some-> op name)
    "start" (some-> graph str)
    ("post" "resolve") (some-> conversation str (#(ffirst (q "SELECT graph FROM conversations WHERE id=?" %))))
    (when (some? card) (:graph (card-of card)))))

(defn api
  "POST /api/cards {op id on-behalf-of? via? external-id? …} from named
   client `client` → [status body]: op start | post | decide | withdraw |
   resolve | get. `check-roles?`: a sign-in mode is on."
  [client {:keys [op id via external-id acting] obo :on-behalf-of :as b} check-roles?]
  (let [person (when obo {:id (str obo) :name (name-of (str obo))})
        author (or person {:id client :name client})]
    (cond
      (not (map? b)) (refused "the body: {op id …}")
      (not (and (string? id) (<= 1 (count id) 128))) (refused "id: the command's id (1–128 characters) — its retries carry the same")
      (and (some? obo) (not (and (string? obo) (<= 1 (count obo) 64)))) (refused "on-behalf-of: a person's id")
      (and check-roles? obo (not (str/starts-with? obo "u-"))) (refused "on-behalf-of: a signed-in person's u- id")
      (and (some? via) (not (and (string? via) (<= 1 (count via) 32)))) (refused "via: the channel, 1–32 characters")
      (and (some? external-id) (not (and (string? external-id) (<= 1 (count external-id) 200)))) (refused "external-id: 1–200 characters")
      (and (some? acting) (not (and obo (string? acting) (<= 1 (count acting) 100)))) (refused "acting: the role on-behalf-of acts as (1–100 characters)")
      :else
      (let [op (some-> op name)
            c (when (#{"decide" "withdraw" "get"} op) (card-of (:card b)))]
        (cond
          ;; a card is of ONE graph: a :graph naming another finds no card (as post! a conversation)
          (and c (some? (:graph b)) (not= (str (:graph b)) (:graph c)))
          [404 {:error (str "no card " (:card b) " in " (:graph b))}]
          ;; a card is decided or withdrawn at this door only by the client that posted it
          ;; (the app's own buttons: /api/tasks, `tasks-api`)
          (and c (#{"decide" "withdraw"} op) (not= client (:client c)))
          [403 {:error (str "not-allowed: card " (:id c) " was posted by another client")}]
          :else
          (case op
            "start" (if (schema/graph-id? (:graph b)) (start! client author b) (refused "graph: the graph's URN"))
            "post" (post! client author b)
            ;; acting: the role the person narrowed themself to — narrowing only (people/narrow)
            "decide" (binding [people/*acting* (if acting {:id (str obo) :role acting} people/*acting*)]
                       (decide! client person b check-roles?))
            "withdraw" (withdraw! client author b)
            "resolve" (resolve! client author b)
            "get" (if c [200 c] [404 {:error (str "no card " (:card b))}])
            (refused "op: start, post, decide, withdraw, resolve or get")))))))

;; --- the inbox ---------------------------------------------------------------------------

(defn- roles-in "SQL: cards with a role of `roles` (or none listed)." [roles]
  [(str " AND c.id IN (SELECT card FROM card_roles WHERE role IN (" (str/join "," (repeat (inc (count roles)) "?")) "))")
   (cons "" (map str/lower-case roles))])

(defn- person-roles
  "Whose roles the inbox reads: nil when roles are not checked (sign-in off
   — every card), else `person`'s as of their last sign-in (or as this
   request names them)."
  [{:keys [id roles]} check-roles?]
  (when check-roles? (vec (or (people/roles-of id) roles []))))

(defn client-settings "Client `n`'s settings, [:clients <n>] — {:ticket-key :decide-url :upload-url}." [n]
  (some (fn [[k v]] (when (= (name k) (str n)) v)) (config/get-in-config [:clients])))

(defn- for-browser
  "Card `c` as the browser shows it: its form's fields (typing/describe of
   its graph's ontology, `profiles` gid → profile) and its type's `wizard`
   pages, its client's `decide-url` / `upload-url` when it decides at its own
   edge; `:node` — the node its conversation is on (a case's card links to
   its case) — comes with it from its query (`with-node`)."
  [profiles c]
  (let [cl (client-settings (:client c))]
    (cond-> c
      (:form c) (assoc :fields (:fields (typing/describe (profiles (:graph c)) (keyword (:form c)))))
      ;; its type's wizard, pages resolved (loretile.wizard): the card walks its form in them
      (:form c) (as-> c (if-let [w (wizard/pages (profiles (:graph c)) (keyword (:form c)))] (assoc c :wizard w) c))
      (:decide-url cl) (assoc :decide-url (:decide-url cl))
      (:upload-url cl) (assoc :upload-url (:upload-url cl)))))

(defn- profile-of "Graph `gid`'s ontology — none when it cannot be read: its card stays in the list, without its form." [gid]
  (fold/profile (graphs/if-readable #(graphs/heads gid))))

(def ^:private node-col
  "SQL: the node a card's conversation (joined as `v`) is on, or NULL — beside `card-cols`, in the same query."
  "CASE WHEN json_extract(v.target, '$.kind')='node' THEN json_extract(v.target, '$.id') END")

(defn- with-node "A row of `card-cols` + `node-col` → the card with its `:node`." [row]
  (let [c (->card row) n (nth row 26 nil)] (cond-> c n (assoc :node n))))

(def ^:private card-cols-c (str/join ", " (map #(str "c." (str/trim %)) (str/split card-cols #","))))

(def inbox-cap "Cards an inbox shows at most, the nearest deadlines first." 200)

(defn- open-graphs
  "The graphs with open cards that `visible?` lets the asker view, as the JSON
   array `open-cards` takes — asked before the limit: cards of graphs the
   asker may not view filled it, and theirs was not there."
  [visible?]
  (w (filterv (or visible? any?) (map first (q "SELECT DISTINCT graph FROM cards WHERE status='open'")))))

(defn- open-cards
  "Open cards of graphs `gs` (`open-graphs`) not past their deadline whose
   roles meet `roles` (nil: every one) and that exclude none of `ids`, by
   deadline (none last), at most one past `inbox-cap` (one that does not read
   back hides no other)."
  [gs roles ids]
  (let [[rsql rps] (when roles (roles-in roles))]
    (keep #(passed-over (str "card " (first %)) (fn [] (with-node %)))
         (apply q (str "SELECT " card-cols-c ", " node-col " FROM cards c LEFT JOIN conversations v ON v.id=c.conversation
                              WHERE c.status='open' AND c.graph IN (SELECT value FROM json_each(?)) AND (coalesce(c.decidable_until, c.deadline) IS NULL OR coalesce(c.decidable_until, c.deadline) > ?)"
                              rsql
                              " AND NOT EXISTS (SELECT 1 FROM json_each(c.exclude) WHERE value IN (" (str/join "," (repeat (count ids) "?")) "))
                               ORDER BY c.deadline IS NULL, c.deadline, c.created LIMIT " (inc inbox-cap))
                       (concat [gs (now)] rps ids)))))

(defn decidable
  "The open cards `person` may decide — of the graphs `visible?`
   lets them view (default every one), their roles meet the
   card's (`check-roles?`), they are not excluded, not past their deadline
   — and, while someone they stand in for is absent (E9), the cards THAT
   person's roles meet (excluding neither of them), each `:for` {id name};
   by deadline (none last), at most `inbox-cap` (`:more` in its meta when
   there are more)."
  [person check-roles? & [visible?]]
  (let [roles (person-roles person check-roles?)
        gs (open-graphs visible?)
        own (open-cards gs roles [(:id person)])
        seen (set (map :id own))
        ;; a stand-in sees only the absent person's cards whose roles they hold themself (claim!)
        mine (when roles (set (map (comp str/lower-case str) (people/held-roles (:id person)))))
        theirs (when roles
                 (for [d (delegators-of (:id person))
                       c (open-cards gs (filterv #(mine (str/lower-case (str %))) (:roles d)) [(:id person) (:id d)])]
                   (assoc c :for (select-keys d [:id :name]))))
        cs (->> (concat own (vals (reduce (fn [m c] (if (or (seen (:id c)) (m (:id c))) m (assoc m (:id c) c))) {} theirs)))
                (sort-by (juxt #(nil? (:deadline %)) #(or (:deadline %) 0) :created)))]
    (with-meta (vec (take inbox-cap cs)) {:more (> (count cs) inbox-cap)})))

(defn inbox
  "«My tasks»: the cards of `decidable` as the browser decides them — each with
   its form's fields (typing/describe of its graph's ontology; its `wizard`
   pages when its type has one) and, when its client takes decisions at its
   own edge, that client's `decide-url` (and `upload-url`)."
  [person check-roles? & [visible?]]
  (let [cs (decidable person check-roles? visible?) profiles (memoize profile-of)]
    (with-meta (mapv #(for-browser profiles %) cs) (meta cs))))

(defn posters "{card id {:author :name}}: who posted the cards of `ids` — their messages' authors." [ids]
  (let [ids (w (vec ids))]
    (into {} (for [[id author nm] (q "SELECT m.value ->> 'card', m.value ->> 'author', m.value ->> 'name'
                                        FROM conversations v, json_each(CASE WHEN json_valid(v.messages) THEN v.messages ELSE '[]' END) m
                                       WHERE v.id IN (SELECT conversation FROM cards WHERE id IN (SELECT value FROM json_each(?)))
                                         AND m.value ->> 'card' IN (SELECT value FROM json_each(?))" ids ids)]
               [id {:author author :name nm}]))))

(defn- why-not
  "Why `person` may not decide card `c` now — decided | withdrawn | expired
   | excluded | role — exactly as claim! would judge it (roles as decide!
   reads them: nil, never signed in, is «role»), or nil: they may (`:for`
   the absent person they would decide it for, E9)."
  [c person check-roles?]
  (let [roles (when check-roles? (people/roles-of (:id person)))]
    (cond
      (#{"decided" "withdrawn"} (:status c)) {:why (:status c)}
      (or (= "expired" (:status c)) (some-> (until-of c) (< (now)))) {:why "expired"}
      (excluded? c (:id person)) {:why "excluded"}
      (and check-roles? (roles-problem c roles))
      ;; claim!'s stand-in: a delegator whose roles meet the card, for a card whose roles the person holds themself
      (let [covered (filter #(nil? (roles-problem c (:roles %))) (delegators-of (:id person)))
            fits (when (nil? (roles-problem c (people/held-roles (:id person)))) covered)]
        (if-let [d (first (remove #(excluded? c (:id %)) fits))]
          {:for (select-keys d [:id :name])}
          {:why (if (seq fits) "excluded" "role")})))))

(def ^:private narrow-keys
  "What a reader who may NOT decide a card sees of it — what a conversation's message gives
   (`conversations` cards-of) and where the case waits: never its exclusions, values, reason,
   client, ticket or for whom it was decided."
  [:id :graph :status :title :outcomes :deadline :decided-by :decider-name :outcome :claimed-at :roles :context-ref :node])

(defn on-node
  "The cards of graph `gid`'s conversations on node `nid` (a case): the
   open ones, and those decided or withdrawn of `run` (the step it still
   waits at: their `context-ref`) — each as the inbox gives it
   (`for-browser`) with, for `person`, `:may` true or `:why` not (`why-not`)."
  [person check-roles? gid nid run]
  (let [profiles (memoize profile-of)]
    (vec (for [c (map #(assoc (->card %) :node nid)
                      (q (str "SELECT " card-cols " FROM cards WHERE conversation IN
                               (SELECT id FROM conversations WHERE graph=? AND json_extract(target, '$.kind')='node' AND json_extract(target, '$.id')=?)
                               AND (status='open' OR context_ref=?) ORDER BY created")
                         gid nid (str run)))
               :let [{:keys [why] :as w} (why-not c person check-roles?)]]
           ;; one who may not decide it sees only what its conversation shows (`narrow-keys`)
           (if why (merge (select-keys c narrow-keys) w) (merge (for-browser profiles c) w {:may true}))))))

(defn open-by-node
  "The OPEN cards of graph `gid`'s conversations on nodes, in one query:
   {node [{:roles :deadline :may?}]} — `:may?` whether `person` may decide it
   (`why-not`). What a process's Cases tab says a case waits for."
  [person check-roles? gid]
  (group-by :node
            (for [row (q (str "SELECT " card-cols ", (SELECT json_extract(target, '$.id') FROM conversations WHERE id=cards.conversation)
                               FROM cards WHERE status='open' AND conversation IN
                               (SELECT id FROM conversations WHERE graph=? AND json_extract(target, '$.kind')='node') ORDER BY created")
                         gid)
                  :let [c (->card (butlast row))]]
              {:node (last row) :roles (:roles c) :deadline (:deadline c) :may? (nil? (:why (why-not c person check-roles?)))})))

(defn stamp
  "What moves when a card that may be `person`'s does — posted, decided,
   withdrawn — for the inbox's poll: a stamp PER PERSON, read through the
   roles index (sign-in off: every card, as every card is theirs), of the
   graphs `visible?` lets them view (default every one)."
  [person check-roles? & [visible?]]
  (let [roles (person-roles person check-roles?)
        ;; E9: the cards of those they stand in for too — and who those are, so it moves when an absence begins or ends
        ds (when roles (delegators-of (:id person)))
        [rsql rps] (when roles (roles-in (distinct (concat roles (mapcat :roles ds)))))
        per (filter #((or visible? any?) (first %))
                    (apply q (str "SELECT c.graph, count(*), max(c.changed) FROM cards c WHERE 1=1" rsql " GROUP BY c.graph") rps))]
    (str (reduce + 0 (map second per)) ":" (reduce max 0 (keep #(nth % 2) per))
         (when (seq ds) (str ":" (str/join "," (map :id ds)))))))

(defn tasks-api
  "POST /api/tasks {op …} — the BROWSER's: `person` the signed-in one (or,
   sign-in off, who the body says): op inbox (default) → {tasks more?} (more:
   only the first `inbox-cap` are here), stamp →
   {stamp}, decide {id card outcome values-ref?} → the claim as the person
   — only for a card whose client decides at no edge of its own (no
   [:clients <client> :decide-url]); one that does is decided there, with
   an E18 ticket (`409 decide-at-client`)."
  [person {:keys [op card] :as b} check-roles? & [visible?]]
  (case (or (some-> op name) "inbox")
    "inbox" (let [ts (inbox person check-roles? visible?)] [200 (cond-> {:tasks ts} (:more (meta ts)) (assoc :more true))])
    "stamp" [200 {:stamp (stamp person check-roles? visible?)}]
    "decide" (let [c (card-of (str card))
                   url (some-> c :client client-settings :decide-url)]
               (cond
                 (not (and (string? (:id b)) (<= 1 (count (:id b)) 128))) (refused "id: the decision's command id")
                 (nil? c) [404 {:error (str "no card " card)}]
                 url [409 {:error "decide-at-client" :decide-url url :client (:client c)}]
                 :else (decide! "loretile" (select-keys person [:id :name]) (assoc (select-keys b [:id :card :outcome :values-ref]) :via "loretile")
                                check-roles?)))
    (refused "op: inbox, stamp or decide")))

