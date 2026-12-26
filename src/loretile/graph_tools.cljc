(ns loretile.graph-tools
  "The READ tools over a folded graph, pure and cljc: the assistant in the
   browser (loretile.tool-defs) and the MCP server for coding agents
   (loretile.mcp) answer with the same functions. Results are written for a
   MODEL: plain lines, English field labels, the graph's own content in its
   own language. Nothing here writes."
  (:require [clojure.string :as str]
            [loretile.fold :as fold]
            [loretile.patch :as patch]
            [loretile.profile :as profile]
            [loretile.design :as design]
            [loretile.schema :as schema]
            [loretile.typing :as typing]
            [loretile.wizard :as wizard]))

(defn words
  "Query words: split on space and punctuation — CLJS regexes have no u
   flag, so \\p{L} would match nothing (the CLAUDE.md gotcha)."
  [s]
  (->> (str/split (str/lower-case (str s)) #"[\s.,;:!?«»\"'()\[\]/\\—–-]+") (filter #(>= (count %) 2))))

(defn fold-text
  "Text as search compares it: lower case, ё as е (a query typed «счет»
   missed «Выставление счёта»). One char for one, so indices still point
   into the original."
  [s]
  (-> (str s) str/lower-case (str/replace "ё" "е")))

(defn stems
  "Query words as search matches them: folded, and a word of 5+ letters
   cut by its last letter and to at most 7 — a crude stand-in for endings,
   so «счета», «счёту» and «счёт» meet at «счет», «invoices» finds
   «invoice». Matching is by substring, so a stem finds every longer form."
  [s]
  (for [w (words (fold-text s))]
    (if (>= (count w) 5) (subs w 0 (min (dec (count w)) 7)) w)))

(defn clip [s n] (let [s (fold/plain-text (str s))] (if (> (count s) n) (str (subs s 0 n) "…") s)))

(defn digest
  "What the earlier parts of ONE document proposed, as lines for the next
   part's prompt (a long document is read in parts, each its own model call
   that would otherwise not know what the others said): one line per item —
   id, «title» when it differs, [kind], a meaning clipped to 120 chars —
   then the links «a —rel→ b». `items` oldest first, {:id :title :meaning
   :kind}; `links` {:from :rel :to :label}, kept when an end is an item.
   Over `cap` chars the most recent and the most linked items stay (taken in
   turn), each with its links, and «…и ещё N» counts what was left out. nil
   with no items. Built from what was gathered — never a model call."
  [items links cap]
  (when (seq items)
    (let [ids (set (map :id items))
          links (filterv #(or (ids (:from %)) (ids (:to %))) links)
          deg (frequencies (mapcat (juxt :from :to) links))
          item-line (fn [{:keys [id title meaning kind]}]
                      (str "- " id (when (and (seq title) (not= title id)) (str " «" title "»"))
                           (when kind (str " [" (profile/qname kind) "]"))
                           (when (seq (str/trim (str meaning))) (str ": " (clip meaning 120)))))
          link-line (fn [{:keys [from rel to label]}]
                      (str "- " from " —" (profile/qname rel) "→ " to (when (and (seq label) (not= label (profile/qname rel))) (str " («" label "»)"))))
          ;; an end outside the items (a node already in the graph) never holds a link back
          shown? (fn [kept {:keys [from to]}] (and (or (kept from) (not (ids from))) (or (kept to) (not (ids to)))))
          recent (reverse items)
          order (distinct (interleave recent (sort-by #(- (deg (:id %) 0)) recent)))
          room (- cap 20)   ; the «…и ещё N» line
          kept (first (reduce (fn [[kept used :as acc] {:keys [id] :as it}]
                                (let [k (conj kept id)
                                      cost (reduce + (inc (count (item-line it)))
                                                   (for [l links :when (and (#{(:from l) (:to l)} id) (shown? k l))]
                                                     (inc (count (link-line l)))))]
                                  (if (> (+ used cost) room) acc [k (+ used cost)])))
                              [#{} 0] order))
          items' (filter (comp kept :id) items)
          links' (filter #(shown? kept %) links)
          more (+ (- (count items) (count items')) (- (count links) (count links')))]
      (str/join "\n" (concat (map item-line items') (map link-line links')
                             ;; i18n-ignore — the app's prompts are Russian
                             (when (pos? more) [(str "…и ещё " more)]))))))

(defn title [kg id] (get-in kg [:concepts id :title] id))

(defn day
  "A timestamp (ms) as YYYY-MM-DD; nil for what is no date (one graph's, in
   nanoseconds, blanked the Graphs page for everyone: 2026-12-25)."
  [ts]
  (when (schema/instant? ts)
    #?(:cljs (subs (.toISOString (js/Date. ts)) 0 10)
       :clj (str (.toLocalDate (.atZone (java.time.Instant/ofEpochMilli ts) java.time.ZoneOffset/UTC))))))

(defn authorship
  "«added by A; last changed by B on YYYY-MM-DD» — nil for a topic with no
   recorded author."
  [kg c]
  (when-let [a (:added-by c)]
    (str "added by " (fold/author-name kg a)
         (when-let [b (:changed-by c)]
           (str "; last changed by " (fold/author-name kg b) (when-let [d (day (:changed-at c))] (str " on " d)))))))

(defn review-note
  "« · reviewed by A on D» or « · not reviewed»: has a person looked at node
   or edge `x` since it last changed (fold/reviewed?) — an agent says when it
   leans on what nobody has checked."
  [kg x]
  (if-let [{:keys [by at]} (:reviewed x)]
    (str " · reviewed by " (fold/author-name kg by) (when-let [d (day at)] (str " on " d)))
    " · not reviewed"))

(defn reviewed-fence
  "The topics of `kg` a person reviewed — a fence for the searches: a reader
   asking for reviewed nodes only."
  [kg]
  #(fold/reviewed? (get-in kg [:concepts %])))

(defn inferred-note
  "« (inferred: why)» on an edge the source does not state; empty otherwise."
  [e]
  (if (:inferred? e)
    (str " (inferred" (when (seq (:justification e)) (str ": " (clip (:justification e) 140))) ")")
    ""))

(defn- snippet
  "~`n` chars of `text` around the first query word it holds."
  [text q n]
  (let [t (fold/plain-text (str text))
        low (fold-text t)
        at (some #(let [i (str/index-of low %)] (when i i)) q)]
    (when at
      (let [start (max 0 (- at (quot n 3)))
            end (min (count t) (+ start n))]
        (str (when (pos? start) "…") (str/replace (subs t start end) #"\s+" " ") (when (< end (count t)) "…"))))))

(defn search-nodes
  "Stem score (`stems`, ё as е) over title (3), definition (1) and material (1 — the 10%
   tolerance of the business dogfood lived in material, where a title and
   definition search never looked); `fence` (the tutor's course) limits
   what can be found, `objects-of` what material a fenced reader sees. Up to
   8 lines «id — title: definition…», with the matching words of material
   when only material matched."
  ([kg fence query] (search-nodes kg fence query nil nil))
  ([kg fence query objects-of] (search-nodes kg fence query objects-of nil))
  ([kg fence query objects-of mode]
   ;; :verbatim — the query as written, a phrase; anything else — its words
   ;; (no vectors in memory: :semantic and :hybrid search by words here)
   (let [q (if (= :verbatim (keyword mode)) [(str/trim (fold-text query))] (distinct (stems query)))
         mat (fn [id] (str/join "\n" (keep :text (if (and fence objects-of) (objects-of id) (fold/concept-objects kg id)))))
         score (fn [[id c]] (let [t (fold-text (:title c)) d (fold-text (:definition c))
                                  m (fold-text (mat id))]
                              (reduce + (for [w q] (+ (if (str/includes? t w) 3 0) (if (str/includes? d w) 1 0)
                                                      (if (str/includes? m w) 1 0))))))
         hits (->> (:concepts kg) (filter #(or (nil? fence) (fence (key %))))
                   (map (juxt identity score)) (filter #(pos? (second %)))
                   (sort-by (comp - second)) (take 8) (map first))]
     (if (empty? hits)
       ;; the way out an agent took on its own in the dogfood: read every title
       (str "no node matches «" query "» (" (count (:concepts kg)) " nodes in the graph) — try other words, "
            "the graph's own language (see describe-ontology), or list-nodes to read every title")
       (str/join "\n" (for [[id c] hits
                            :let [head (fold-text (str (:title c) " " (:definition c)))
                                  only-mat? (not-any? #(str/includes? head %) q)]]
                        (str id " — " (:title c)
                             (when (:kind c) (str " [" (profile/qname (:kind c)) "]"))
                             ": " (clip (:definition c) 120) (review-note kg c)
                             (when only-mat? (when-let [s (snippet (mat id) q 140)] (str "\n    material: " s))))))))))

(defn format-hits
  "Search hits from the graph store (FTS, best first: {:id :class :short
   :parent}) as `search-nodes` lines: a hit on material names its topic, with
   the matching words; up to 8 topics, each once. nil when none is a topic of
   `kg` inside `fence`."
  [kg fence hits]
  (let [lines (->> hits
                   (keep (fn [{:keys [id class short parent]}]
                           (let [cid (if (= "concepts" class) id parent)]
                             (when (and (get-in kg [:concepts cid]) (or (nil? fence) (fence cid)))
                               [cid (when (not= "concepts" class) short)]))))
                   (reduce (fn [acc [cid mat]] (if (some #(= cid (first %)) acc) acc (conj acc [cid mat]))) [])
                   (take 8))]
    (when (seq lines)
      (str/join "\n" (for [[cid mat] lines
                           :let [c (get-in kg [:concepts cid])]]
                       (str cid " — " (:title c)
                            (when (:kind c) (str " [" (profile/qname (:kind c)) "]"))
                            ": " (clip (:definition c) 120) (review-note kg c)
                            (when mat (str "\n    material: " (clip mat 140)))))))))

(defn- edge-props-note
  "An edge's own properties, inline after its endpoint: « {since = 2024}»."
  [e]
  (when-let [ps (seq (fold/edge-props e))]
    (str " {" (str/join "; " (for [[k v] ps] (str (profile/qname k) " = " v))) "}")))

(defn open-node
  "One node for the model: definition, every relation both ways (the
   the model's own words), material with its levels, question COUNTS
   (never stems) when it has some. `fence` = the
   tutor's course: nothing outside it is named; `objects-of` (optional) =
   what a learner of that course reads instead of every object;
   `material-chars` = how much of each piece of material to show (160 for
   the assistant's prompts; the MCP server asks for much more — a business
   dogfood agent read «the list is cut off» where the graph held all 12
   PO exceptions)."
  [{:keys [kg fence objects-of material-chars] :or {material-chars 160}} id]
  (if-let [c (when (or (nil? fence) (fence id)) (get-in kg [:concepts id]))]
    (let [es (:edges kg)
          p (fold/profile kg)
          ;; a link the model inferred (the source does not state it) says so,
          ;; with its reason — an agent must tell a quote from a guess
          rel (fn [pred f] (->> es (filter pred) (filter #(or (nil? fence) (fence (f %))))
                                (map #(str (title kg (f %)) (edge-props-note %) (inferred-note %))) (str/join ", ")))
          objs (if (and fence objects-of) (objects-of id) (fold/concept-objects kg id))
          items (fold/concept-items kg id)
          srcs (for [e es :when (and (= id (:from e)) (= :grounded-in (:type e)))]
                 (get-in kg [:sources (:to e) :title] (:to e)))]
      (str/join "\n"
                (remove nil?
                        (concat
                         [(str id " — " (:title c) (when (fold/stale? kg id) " [STALE]")
                               (let [k (profile/qname (or (:kind c) "node")) l (profile/kind-label p (:kind c))]
                                 (str " [" k (when (and l (not= l k)) (str ": " l)) "]")))
                          (str "definition: " (:definition c))
                          ;; what a person set on the node (2026-11-19)
                          (when-let [ps (seq (fold/node-props c))]
                            (str "properties: " (str/join "; " (for [[k v] ps] (str (profile/qname k) " = " (if (typing/vault-ref? v) "(personal: kept in the vault, not shown)" v))))))
                          ;; the passage it was written from, as it read then: after an
                          ;; update, set it beside read-source to see what changed
                          (when (seq (:evidence c)) (str "quote from its source: «" (clip (:evidence c) 400) "»"))
                          (authorship kg c)
                          (cond
                            ;; E8: what happened, written by a client — not a fact a person curated
                            (fold/record-node? p c) (str "a RECORD written by " (fold/author-name kg (:added-by c)) ": what happened, kept as written — not a curated fact, never reviewed")
                            (:reviewed c) (let [{:keys [by at]} (:reviewed c)] (str "reviewed by " (fold/author-name kg by) (when-let [d (day at)] (str " on " d))))
                            :else "not reviewed: no person has looked at it since it last changed")]
                         ;; every relation, both ways, in the model's own words
                         (for [r (profile/relations p) :when (not= :grounded-in (:id r))
                               :let [out (not-empty (rel #(and (= (:id r) (:type %)) (= id (:from %))) :to))
                                     in (not-empty (rel #(and (= (:id r) (:type %)) (= id (:to %))) :from))]
                               :when (or out in)]
                           (str (when out (str (:label r) ": " out))
                                (when (and out in) "; ")
                                (when in (str (or (:inverse r) (:label r)) " ← " in))))
                         [(when (seq srcs) (str "sources: " (str/join "; " srcs)))
                          (str "material (" (count objs) "):")
                          (str/join "\n" (for [o objs] (str "  - [" (name (:kind o)) (when (:level o) (str ", " (name (:level o)))) ", " (:locale o)
                                                           (when (:origin o) (str ", " (name (:origin o)))) "] " (clip (:text o) material-chars))))
                          (when (seq items)
                            (str "questions: " (count items)
                                 (when (seq items)
                                   (str " (" (str/join ", " (for [[k n] (frequencies (map #(str (name (:kind %)) "@" (name (:level %))) items))]
                                                             (str n "× " k))) ")"))))
                          (when (= :deprecated (:status c)) "status: DEPRECATED — kept for history, not for new courses")
                          (when-let [gaps (seq (get (fold/cq-gaps kg) id))]
                            (str "unanswered competency questions: " (str/join " | " (map :question gaps))))]))))
    (if (and fence (get-in kg [:concepts id]))
      (str id " is outside this course — stay within its topics")
      (str "no node with id " id))))

(defn list-nodes
  "Every node, or those of one type, or only the STALE ones (their source
   changed since they were written — what to re-check after an update), or
   only those a person reviewed: «id — title [type] · review», foundations
   first along the ordering relation."
  ([kg type] (list-nodes kg type false))
  ([kg type stale?] (list-nodes kg type stale? false))
  ([kg type stale? reviewed?]
  (let [p (fold/profile kg)
        ids (fold/topo-order kg (set (keys (:concepts kg))) (profile/ordering-relation p))
        ids (if type (filter #(= type (get-in kg [:concepts % :kind])) ids) ids)
        ids (if stale? (filter #(fold/stale? kg %) ids) ids)
        ids (if reviewed? (filter (reviewed-fence kg) ids) ids)]
    (if (empty? ids)
      (cond stale? "no stale nodes: no source changed under what the graph says"
            reviewed? "no node a person has reviewed"
            type (str "no nodes of type " (profile/qname type))
            :else "the graph is empty")
      (str/join "\n" (for [id ids :let [c (get-in kg [:concepts id])]]
                       (str id " — " (:title c) (when (:kind c) (str " [" (profile/qname (:kind c)) "]")) (review-note kg c))))))))

(defn list-edges
  "Relations as lines «from-title (id) —reads as→ to-title (id)», optionally
   only one relation and/or only those touching one node; grounded-in
   (node → source) is left out unless asked for. Capped at `cap` lines, the
   rest counted — an agent asking «who keeps which store» gets one answer
   instead of opening every node (dogfood 2026-10-14, Q5: 22 turns)."
  ([kg relation node] (list-edges kg relation node 200))
  ([kg relation node cap] (list-edges kg relation node cap false))
  ([kg relation node cap reviewed?]
   (let [p (fold/profile kg)
         es (->> (:edges kg)
                 (filter #(if relation (= relation (:type %)) (not= :grounded-in (:type %))))
                 (filter #(or (nil? node) (= node (:from %)) (= node (:to %))))
                 (filter #(or (not reviewed?) (fold/reviewed? %)))
                 (sort-by (juxt (comp profile/qname :type) :from :to)))
         label (fn [id] (str (or (get-in kg [:concepts id :title]) (get-in kg [:sources id :title]) id) " (" id ")"))
         lines (for [{:keys [from to type] :as e} (take cap es)]
                 (str (label from) " —" (profile/label p type) "→ " (label to) (edge-props-note e) (inferred-note e)
                      (when-not (= :grounded-in type) (review-note kg e))))]
     (cond
       (and relation (nil? (profile/relation p relation))) (str "no relation " (profile/qname relation) " in this ontology (see describe-ontology)")
       (empty? es) "no such edges"
       :else (str (str/join "\n" lines)
                  (when (> (count es) cap) (str "\n… and " (- (count es) cap) " more (narrow by relation or node)")))))))

(defn- choices
  "Enum values as an agent writes them, each with its label (English, else
   any): «\"dev\" (Development) | \"prod\"»."
  [enum labels]
  (str/join " | " (for [x enum :let [l (get labels (str x))
                                     l (if (map? l) (or (get l "en") (first (vals l))) l)]]
                    (str (pr-str x) (when (seq l) (str " (" l ")"))))))

(defn- field-line
  "One calculated field: «- digest: sha256, required — from Digested, Candidate»."
  [{:keys [name value required nullable enum labels item-enum item-labels min max patterns origin description type-refs item-type-refs implements personal written-by]}]
  (str "    - " name ": " value
       (when required ", required") (when nullable ", may be null")
       ;; E14, E8
       (when personal ", PERSONAL: sent as a value, kept in the server's vault, read back as {\"vault\": id}")
       (when written-by (str ", written only by the client " written-by))
       (when enum (str ", one of " (choices enum labels)))
       ;; a type-ref (E12): the name of a type or interface of this ontology
       (when type-refs (str ", names a type" (when implements (str " implementing " implements)) ": one of " (str/join " | " (map pr-str type-refs))))
       (when item-type-refs (str ", each names a type: one of " (str/join " | " (map pr-str item-type-refs))))
       (when item-enum (str ", each one of " (choices item-enum item-labels)))
       (when min (str ", min " min)) (when max (str ", max " max))
       (when (seq patterns) (str ", matching " (str/join " and " patterns)))
       " — from " (str/join ", " origin)
       (when (seq description) (str ": " description))))

(defn typed-lines
  "What a node of each type must hold (typed ontologies, loretile.typing):
   its interfaces and its calculated fields — an agent reads them before it
   writes a node, so the write is not refused."
  [p]
  (when (typing/typed? p)
    (str "\ninterfaces (roles a type implements; a relation that ends at one accepts every type implementing it): "
         (str/join ", " (for [i (:interfaces p)] (str (profile/qname (:id i)) (when (seq (:extends i)) (str " (extends " (str/join ", " (map profile/qname (sort (:extends i)))) ")")))))
         "\nfields of each type (free properties, under \"properties\"; a type with none is open):\n"
         (str/join "\n" (for [t (:node-types p) :when (typing/checked? p (:id t))
                               :let [{:keys [interfaces fields]} (typing/describe p (:id t))]]
                           (str "- " (profile/qname (:id t)) (when (seq interfaces) (str " (implements " (str/join ", " interfaces) ")"))
                                (when (:record t) ", a RECORD type: written by a client only, never changed, not curated")
                                (when (:identity t) (str ", identified by " (:identity t))) ":\n"
                                (str/join "\n" (map field-line fields)))))
         (when-let [rs (seq (filter #(or (seq (:fields %)) (seq (:rules %)) (true? (:owns? %))) (:relations p)))]
           (str "\nrelations with rules (how many edges of it a node has: max is refused at the write, min is a gap to fill; fields of the edge under \"properties\"; OWNS: a composition — its to node is made with its from node, in the same change, and belongs to it):\n"
                (str/join "\n" (for [r rs :let [{:keys [fields rules]} (typing/describe-relation p (:id r))]]
                                  (str "- " (profile/qname (:id r))
                                       (when (true? (:owns? r)) " OWNS")
                                       (when (seq rules) (str ": " (str/join "; " (map typing/rule-text rules))))
                                       (when (seq fields) (str "\n" (str/join "\n" (map field-line fields))))))))))))

(defn declared-lines
  "An ontology's typed model AS DECLARED — value types, interfaces (their own
   fields, what they extend), types (their own fields, interfaces, identity)
   — for whoever extends it (the assistant in an ontology graph), so a field
   is introduced once and a value type reused. nil when nothing is declared."
  [p]
  (when (typing/typed? p)
    (let [decl (fn [d] (if-not (map? d)
                         (pr-str d)
                         (str (or (:value d) "(narrows)")
                              (when (:required d) ", required") (when (:nullable d) ", may be null")
                              (when (:enum d) (str ", one of " (str/join " | " (map pr-str (:enum d)))))
                              (when (:pattern d) (str ", matching " (:pattern d)))
                              (when (:min d) (str ", min " (:min d))) (when (:max d) (str ", max " (:max d))))))
          fields (fn [fs] (if (map? fs) (str/join "; " (for [[n d] (sort-by key fs)] (str n ": " (decl d)))) (pr-str fs)))
          names (fn [xs] (str/join ", " (map profile/qname (sort xs))))]
      (str "\nvalue types: " (or (not-empty (str/join ", " (for [v (:value-types p)] (str (profile/qname (:id v)) " (" (decl (:decl v)) ")")))) "none")
           "\ninterfaces: " (or (not-empty (str/join "; " (for [i (:interfaces p)]
                                                            (str (profile/qname (:id i)) (when (seq (:extends i)) (str " extends " (names (:extends i))))
                                                                 (when (seq (:fields i)) (str " {" (fields (:fields i)) "}"))))))
                               "none")
           "\ntypes with declarations: "
           (or (not-empty (str/join "; " (for [t (:node-types p) :when (or (seq (:fields t)) (seq (:implements t)) (:identity t))]
                                          (str (profile/qname (:id t)) (when (seq (:implements t)) (str " implements " (names (:implements t))))
                                               (when (:identity t) (str ", identity " (:identity t)))
                                               (when (seq (:fields t)) (str " {" (fields (:fields t)) "}"))))))
               "none")
           (when-let [rs (seq (filter #(or (seq (:fields %)) (seq (:rules %)) (true? (:owns? %))) (:relations p)))]
             (str "\nrelations with declarations: "
                  (str/join "; " (for [r rs]
                                   (str (profile/qname (:id r))
                                        (when (true? (:owns? r)) " owns")
                                        (when (seq (:rules r)) (str " (" (str/join ", " (map #(try (typing/rule-text %) (catch #?(:clj Exception :cljs :default) _ (pr-str %))) (:rules r))) ")"))
                                        (when (seq (:fields r)) (str " {" (fields (:fields r)) "}")))))))))))

(defn check-model
  "The ontology's model check (loretile.typing) in a reader's words: every
   problem with the principle it breaks and how to fix it (loretile.design)
   — of the types an ontology graph defines, or of a data graph's copy.
   Computed, never a model's opinion."
  [kg]
  (let [v (fold/defined kg)
        ps (typing/problems v)
        n-checked (count (filter #(typing/checked? v (:id %)) (:node-types v)))]
    (str
      (cond
        (not (typing/typed? v))
        "This ontology declares no fields, interfaces or value types yet: its types are open (a node takes any properties). Declare fields on a type, or once in an interface several types implement, to have every write checked."
        (empty? ps)
        (str "The ontology calculates: " (count (:node-types v)) " types (" n-checked " with declared fields), "
             (count (:interfaces v)) " interfaces, " (count (:value-types v)) " value types. Every write to a graph using it is checked against its types.")
        :else
        (str (count ps) " problem" (when (< 1 (count ps)) "s") " — no data graph takes a copy (and none moves to this version) until they are gone; "
             "while the ontology is written its graph keeps them, refusing only what can never become right (a malformed declaration, an unsafe pattern, a cycle, implements / extends between the wrong kinds):\n"
             (str/join "\n" (for [p (take 20 ps)] (str "- " (design/advice p))))))
    ;; a wizard's names: reported, never blocking (a wizard is how a form is shown)
    (when-let [ws (when (empty? ps) (wizard/problems v))]
      (str "\nWizards — what a page names that is not there (the form shows the rest):\n"
           (str/join "\n" (for [p (take 20 ws)] (str "- " (design/advice p)))))))))

(defn describe-ontology
  "The graph's vocabulary: node types and relations with their words."
  [kg]
  (let [p (fold/profile kg)]
    (str "ontology: " (:title p) (when (seq (:brief p)) (str " — " (:brief p))) "\n"
         (when-let [{:keys [team contact]} (not-empty (:owner kg))]
           (str "owner: " team (when (seq contact) (str " (" contact ")")) " — who answers for this graph\n"))
         "node types:\n" (profile/node-type-lines p) "\n"
         "relations (id — reads as; from → to; the [ordering] one is what the layout follows, and reads from the LATER node to the EARLIER one):\n" (profile/relation-lines p)
         ;; the fields: in an ontology graph, of the types it defines; else of the copy
         (typed-lines (fold/defined kg))
         (when-let [qs (seq (vals (:cqs kg)))]
           (str "\ncompetency questions the graph must answer: " (str/join " | " (map :question qs)))))))

(defn- about
  "What conversation `c` is on, in words (the server annotates its :title)."
  [{{:keys [kind id from to node]} :target t :title removed :removed}]
  (str (case kind
         "node" (str "node «" t "» (" id ")")
         "edge" (str "link " t " (" from " → " to ")")
         "object" (str "material " id " on «" t "» (" node ")")
         "item" (str "question " id " on «" t "» (" node ")")
         "view" (str "view «" t "» (" id ")")
         "the graph")
       (when removed " (removed)")))

(defn conversations-text
  "Conversations (loretile.server.conversations, :title annotated) one a
   line: «id — [open] on node «title» (id) · n messages · last day: first
   message»; `graph?` names each one's graph; a search's hit says under it
   why it matched and quotes the best-matching message."
  [cs status & [graph?]]
  (if (empty? cs)
    (str "no " (when (#{"open" "resolved"} status) (str status " ")) "conversations")
    (str/join "\n" (for [{:keys [id status messages changed graph] {:keys [why words message]} :match :as c} cs
                         :let [m (first messages)]]
                     (str id " — [" status "] on " (about c) (when graph? (str " in graph " graph))
                          " · " (count messages) (if (= 1 (count messages)) " message" " messages")
                          (when-let [d (day changed)] (str " · last " d))
                          ": " (clip (:text m) 200)
                          (when why
                            (str "\n  matched: " (if (= "meaning" why) "similar in meaning" (str "words: " (str/join ", " words)))
                                 (when (= "both" why) " (and meaning)")
                                 (when (and message (not= (:id message) (:id m))) (str " · " (:name message) ": «" (clip (:text message) 200) "»")))))))))

(defn conversation-text
  "One conversation whole: what it is on, its status, every message «name,
   day: text» (a passage it came from after «source:»), how it was resolved."
  [{:keys [id status messages resolved] :as c}]
  (str/join "\n" (concat [(str id " — " status " conversation on " (about c))]
                         (for [{:keys [name at text source]} messages]
                           (str "- " name (when-let [d (day at)] (str ", " d)) ": " text
                                (when (seq source) (str "\n  source: «" (clip source 600) "»"))))
                         (when resolved
                           [(str "resolved by " (:name resolved) (when-let [d (day (:at resolved))] (str " on " d))
                                 (when (seq (:note resolved)) (str ": " (:note resolved))))]))))

(defn check-cqs
  "Every competency question with its check — computed by the fold, never
   judged by a model — and the relations no question needs."
  [kg]
  (let [report (fold/cq-report kg)
        loose (fold/unjustified-relations kg)]
    (if (and (empty? report) (empty? loose))
      "no competency questions in this graph"
      (str/join "\n"
                (concat
                 (for [{:keys [id question pattern check]} report]
                   (str id " — " question
                        (when pattern (str " [" (profile/qname (:relation pattern))
                                           (when (:from-type pattern) (str " from " (profile/qname (:from-type pattern)))) "]"))
                        (if check
                          (str ": answered " (:answered check) "/" (:asked check)
                               (when (seq (:gaps check)) (str "; gaps: " (str/join ", " (map #(title kg %) (:gaps check))))))
                          ": no pattern — a person judges it")))
                 (when (seq loose)
                   [(str "relations no question needs: " (str/join ", " (map profile/qname loose)))]))))))

;; --- the source behind a node (2026-10-21) ----------------------------------
;; Measured: on one handbook page an agent reading the raw document scored
;; ~70/70 and the graph ~55/70 — the intake loses detail (the Thursday
;; payment run, NetSuite). So the graph navigates and the document answers:
;; with the source texts at hand (`texts` = {source-id text}, loaded by the
;; MCP server from a folder), a node opens onto the passage it was written
;; from, and a search over the sources names the nodes written from there.

(defn- window-at
  "`cap` chars of `text` around `pos`: a third before, the rest after."
  [text pos cap]
  (let [n (count text)
        start (max 0 (min (- pos (quot cap 3)) (- n cap)))
        end (min n (+ start cap))]
    [start end (subs text start end)]))

(defn- source-ids-of [kg id]
  (distinct (for [e (:edges kg) :when (and (= id (:from e)) (= :grounded-in (:type e)))] (:to e))))

(defn- probe
  "Where an anchor (a quote, a title) first occurs in folded text, by its
   first 60 chars; nil when it does not."
  [low a]
  (let [a (str/trim (fold-text (fold/plain-text (str a))))
        a (subs a 0 (min 60 (count a)))]
    (when (>= (count a) 4) (str/index-of low a))))

(defn- closest-paragraph
  "Where in `text` the paragraph sharing most stems with `words` starts
   (at least two in common); nil when none does."
  [text words]
  (let [q (distinct (remove #(< (count %) 3) (stems words)))
        low (fold-text text)
        starts (cons 0 (loop [from 0 acc []]
                         (if-let [i (str/index-of text "\n\n" from)] (recur (+ i 2) (conj acc (+ i 2))) acc)))
        best (->> (partition 2 1 (concat starts [(count text)]))
                  (map (fn [[a b]] [a (count (filter #(str/includes? (subs low a b) %) q))]))
                  (sort-by (comp - second))
                  first)]
    (when (and best (>= (second best) 2)) (first best))))

(defn read-source
  "The passage of each source a node was written from: `cap` chars around
   `query` when given (its first stem found), else around the node's
   evidence quote, its material or its title. A source the server has no
   text for says so and shows the stored quote."
  [kg texts id query cap]
  (let [c (get-in kg [:concepts id])
        cap (max 500 (min 12000 (or cap 3000)))]
    (cond
      (nil? c) (str "no node with id " id)
      (empty? (source-ids-of kg id)) (str id " has no source: it was written by a person, or before sources were kept")
      :else
      (str/join
       "\n\n"
       (for [sid (source-ids-of kg id)
             :let [s (get-in kg [:sources sid]) t (get texts sid) stitle (or (:title s) sid)]]
         (if-not t
           (str "source «" stitle "»: its text is not available to this server"
                (when (seq (:evidence c)) (str "\nthe quote the node was written from: «" (:evidence c) "»")))
           (let [low (fold-text t)
                 qpos (when (seq query) (some #(str/index-of low %) (stems query)))
                 ;; a node with a quote is found BY its quote: its title alone
                 ;; («Payment run») would match a heading and hide that the
                 ;; sentence it was written from is gone
                 anchors (if (seq (:evidence c))
                           [(:evidence c)]
                           (concat (map :text (fold/concept-objects kg id)) [(:title c)]))
                 pos (or qpos (some #(probe low %) anchors))
                 ;; the exact words are gone (the source changed under the node):
                 ;; the paragraph sharing most of the quote's words is where it was —
                 ;; from the top of a long page an agent never found it (change test
                 ;; 2026-10-23: «$300 a night» sought at the start of a 67k-char page)
                 near (when (and (not pos) (seq (:evidence c))) (closest-paragraph t (str (:evidence c) " " (:title c))))
                 [a b w] (window-at t (or pos near 0) cap)]
             (str "source «" stitle "» (chars " a "–" b " of " (count t)
                  (cond qpos (str ", around «" query "»")
                        pos ", around the node's quote"
                        near ", around the passage closest to the node's quote — its exact words are no longer in the source: it CHANGED"
                        :else (str ", from the start — " (if (seq query) (str "«" query "» not found") "the quote was not found")))
                  "):\n" w))))))))

(defn search-sources
  "Paragraphs of the source texts that hold the query's words (stems, ё as
   е), best first: «source @ char: passage», and the nodes written from
   that passage — the way back from the document into the graph."
  [kg texts query]
  (let [q (distinct (stems query))
        paras (for [[sid t] texts
                    :let [low (fold-text t)
                          ;; paragraphs: split on blank lines, keep offsets
                          starts (cons 0 (loop [from 0 acc []]
                                           (if-let [i (str/index-of t "\n\n" from)]
                                             (recur (+ i 2) (conj acc (+ i 2)))
                                             acc)))]
                    [a b] (partition 2 1 (concat starts [(count t)]))
                    :let [p (subs low a b)
                          hit (count (filter #(str/includes? p %) q))]
                    :when (pos? hit)]
                {:sid sid :a a :b b :hit hit :text (subs t a b)})
        best (take 6 (sort-by (juxt (comp - :hit) :sid :a) paras))]
    (cond
      (empty? texts) "no source texts are loaded on this server"
      (empty? q) "say what to look for"
      (empty? best) (str "no source passage matches «" query "»")
      :else
      (str/join
       "\n\n"
       (for [{:keys [sid a b text]} best
             :let [from (for [[cid c] (sort-by key (:concepts kg))
                              :when (and (some #{sid} (source-ids-of kg cid))
                                         (when-let [i (probe (fold-text (get texts sid)) (:evidence c))] (<= a i b)))]
                          (str cid))]]
         (str "«" (get-in kg [:sources sid :title] sid) "» @ " a ": "
              (let [w (str/replace (str/trim text) #"\s+" " ")] (if (> (count w) 600) (str (subs w 0 600) "…") w))
              (when (seq from) (str "\n    nodes written from here: " (str/join ", " from)))))))))

;; --- cycles: the topics that lie on a directed loop --------------------------------

(def cycle-edge-cap
  "`cycles` reads at most this many links (a work cap that counts, never a
   clock): past it the answer is over the first ones, in (from, relation, to)
   order, and says :partial."
  5000000)

(defn cycles
  "The topics on a directed cycle: strongly connected components (Tarjan,
   iterative — no recursion depth) of more than one topic, and a topic linked
   to itself. `ids`: every topic id, SORTED (index order is id order);
   `edges`: anything `reduce` walks, of [from to] (ends that are not topics
   left out; read in (from, relation, to) order, which matters only past
   `cycle-edge-cap`). DETERMINISTIC — the same graph, the same answer, byte
   for byte: components biggest first, ties by their smallest id; each one's
   topics in the order a walk along its links runs from its smallest id
   (out-links, smallest id first) — a simple cycle reads as it goes round.
   Cut at `limit` topics (the last component cut too). → {:cycles [[id …] …]
   :count n-components :topics n-on-cycles :truncated? :partial?}."
  [ids edges limit]
  (let [ids (vec ids) n (count ids)
        ix (persistent! (reduce-kv (fn [m i id] (assoc! m id i)) (transient {}) ids))
        src (volatile! (transient [])) dst (volatile! (transient [])) partial? (volatile! false)
        _ (reduce (fn [k [f t]]
                    (if (>= k cycle-edge-cap)
                      (do (vreset! partial? true) (reduced k))
                      (let [a (get ix f) b (get ix t)]
                        (if (and a b) (do (vswap! src conj! a) (vswap! dst conj! b) (inc k)) k))))
                  0 edges)
        src (persistent! @src) dst (persistent! @dst) m (count src)
        ;; the links as adjacency lists: topic a's out-links are adj[off[a] .. off[a+1])
        ^ints off (int-array (inc n)) ^ints adj (int-array m) ^ints self (int-array n)
        _ (dotimes [e m] (let [a (int (nth src e))] (aset off (inc a) (inc (aget off (inc a))))))
        _ (dotimes [i n] (aset off (inc i) (+ (aget off (inc i)) (aget off i))))
        ^ints pos (aclone off)
        _ (dotimes [e m] (let [a (int (nth src e)) b (int (nth dst e))]
                           (when (== a b) (aset self a 1))
                           (aset adj (aget pos a) b) (aset pos a (inc (aget pos a)))))
        ^ints index (int-array n -1) ^ints low (int-array n) ^ints on (int-array n)
        ^ints stk (int-array n) ^ints cs (int-array n) ^ints ce (int-array n)
        comps (volatile! (transient []))]
    ;; Tarjan with its own call stack: cs (the topic), ce (its next link); `push` a topic to enter, -1 none
    (loop [r 0 idx 0]
      (when (< r n)
        (if (not= -1 (aget index r))
          (recur (inc r) idx)
          (recur (inc r)
                 (long
                  (loop [idx idx sp 0 csp 0 push r]
                    (if (>= push 0)
                      (do (aset index push idx) (aset low push idx) (aset stk sp push) (aset on push 1)
                          (aset cs csp push) (aset ce csp (aget off push))
                          (recur (inc idx) (inc sp) (inc csp) -1))
                      (if (zero? csp)
                        idx
                        (let [v (aget cs (dec csp)) p (aget ce (dec csp))]
                          (if (< p (aget off (inc v)))
                            (let [w (aget adj p)]
                              (aset ce (dec csp) (inc p))
                              (if (== -1 (aget index w))
                                (recur idx sp csp (long w))
                                (do (when (== 1 (aget on w)) (aset low v (min (aget low v) (aget index w))))
                                    (recur idx sp csp -1))))
                            (let [csp (dec csp)]
                              (when (pos? csp) (let [u (aget cs (dec csp))] (aset low u (min (aget low u) (aget low v)))))
                              (if (== (aget low v) (aget index v))
                                ;; v roots a component: it and what lies above it on the stack
                                (let [base (long (loop [k (dec sp)] (aset on (aget stk k) 0) (if (== v (aget stk k)) k (recur (dec k)))))]
                                  (when (or (> (- sp base) 1) (== 1 (aget self v)))
                                    (vswap! comps conj! (mapv #(aget stk %) (range base sp))))
                                  (recur idx base csp -1))
                                (recur idx sp csp -1)))))))))))))
    (let [comps (sort-by (fn [c] [(- (count c)) (apply min c)]) (persistent! @comps))
          walk (fn [c room]   ; preorder along out-links inside c, from its smallest, smallest first; its first `room`
                 (let [in (set c)]
                   (loop [st [(apply min c)] seen #{} out []]
                     (if-let [v (when (< (count out) room) (peek st))]
                       (if (seen v)
                         (recur (pop st) seen out)
                         (let [nb (->> (range (aget off v) (aget off (inc v))) (map #(aget adj %))
                                       (filter in) (remove seen) distinct sort)]
                           (recur (into (pop st) (reverse nb)) (conj seen v) (conj out v))))
                       out))))
          total (reduce + (map count comps))
          shown (loop [cs comps room limit out []]
                  (if (or (empty? cs) (<= room 0))
                    out
                    (let [c (walk (first cs) room)]
                      (recur (rest cs) (- room (count c)) (conj out (mapv ids c))))))]
      {:cycles shown :count (count comps) :topics total
       :truncated? (> total limit) :partial? @partial?})))

(defn kg-cycles
  "`cycles` over a folded graph: its current links (grounded-in aside; of
   `relation` only, when given), in the order the server reads its rows."
  [kg relation limit]
  (cycles (sort (keys (:concepts kg)))
          (->> (:edges kg)
               (filter #(if relation (= relation (:type %)) (not= :grounded-in (:type %))))
               (map (juxt :from (comp profile/qname :type) :to)) sort
               (map (fn [[f _ t]] [f t])))
          limit))

(defn cycles-text
  "`cycles`' answer for a model: each component in walk order (its first 20
   topics), at most 50 components; `title-of` names a topic."
  [title-of {:keys [cycles topics truncated? partial?] n :count}]
  (if (zero? n)
    (str "no cycles: no topic can be reached back from itself along the links" (when partial? " (only the first links were read)"))
    (str/join "\n"
              (concat
               [(str n (if (= 1 n) " cycle" " cycles") " (strongly connected components; a topic linked to itself counts), "
                     topics " topics on them; biggest first, each in the order its links run from its smallest id"
                     (when truncated? (str "; the first " (reduce + (map count cycles)) " topics shown"))
                     (when partial? "; only the first links were read"))]
               (for [[i c] (map-indexed vector (take 50 cycles))]
                 (str (inc i) ". " (count c) (if (= 1 (count c)) " topic" " topics") ": "
                      (str/join " → " (map #(str (title-of %) " (" % ")") (take 20 c)))
                      (when (> (count c) 20) " …")))
               (when (> (count cycles) 50) [(str "… " (- (count cycles) 50) " more cycles")])))))

(defn validate-json
  "MCP's validate-json over a folded graph (the stdio server's file):
   `args` checked against the graph — or, with `ontology` (any value), its
   ontology alone (`patch/scratch`) — as `patch/validate` answers, in JSON."
  [kg args]
  (let [args (dissoc args :graph)
        why (patch/validation-problem args)
        r (when-not why (if (contains? args :ontology) (patch/scratch kg "file" nil) kg))
        answer (cond why {:error why}
                     (:error r) r
                     :else (patch/validate args (fold/map-reader r)))]
    ;; the server answers this tool itself (server/mcp.clj: the endpoint's JSON)
    #?(:cljs (js/JSON.stringify (clj->js answer) nil 1) :clj (pr-str answer))))

(defn get-schema
  "MCP's get-schema over a folded graph (the stdio server's file): its
   ontology as one JSON Schema document (`patch/json-schema`; an ontology
   graph's vocabulary as written), or {unchanged, version} when `version` is
   its x-version — in JSON."
  [kg {:keys [version]}]
  (let [doc (patch/json-schema (fold/defined kg))
        v (get doc "x-version")
        answer (if (= version v) {:unchanged true :version v} doc)]
    ;; the server answers this tool itself (server/mcp.clj: the endpoint's JSON)
    #?(:cljs (js/JSON.stringify (clj->js answer)) :clj (pr-str answer))))

;; --- the tools as MCP offers them --------------------------------------------------

(def tools
  "The read tools as MCP offers them — the stdio server over a log.edn
   (mcp.cljs) and the server's /api/mcp (server/mcp.clj) list the same ones.
   `:run` takes the graph, the call's arguments and a context ({:texts} — the
   source documents, for the `:sources?` tools; {:conversations} — the
   server's, for the `:conversations?` tools). The assistant's declarations of
   them are these (loretile.tool-specs): every one a read, no argument beyond
   its schema's; `:output` :json where it answers JSON."
  (mapv
   #(-> % (assoc :effect :read) (assoc-in [:inputSchema :additionalProperties] false))
  [{:name "describe-ontology"
    :description "The graph's vocabulary: who owns the graph, node types and relations with what each means (how it reads, from which type to which) and the competency questions the graph must answer. Call first."
    :inputSchema {:type "object" :properties {}}
    :run (fn [kg _ _] (describe-ontology kg))}
   {:name "list-nodes"
    :description "Every node «id — title [type] · whether a person reviewed it», foundations first along the ordering relation; optionally only one node type, only the STALE nodes (their source changed since they were written — after an update, what to re-check: open each, compare its quote with read-source), or only the nodes a person reviewed."
    :inputSchema {:type "object" :properties {:type {:type "string" :description "node type id (from describe-ontology)"}
                                              :stale {:type "boolean" :description "only nodes whose source changed"}
                                              :reviewed {:type "boolean" :description "only nodes a person reviewed since they last changed"}}}
    :run (fn [kg {:keys [type stale reviewed]} _] (list-nodes kg (some-> type not-empty keyword) (true? stale) (true? reviewed)))}
   {:name "search-nodes"
    :description "Find nodes by words in their title, definition and material (word endings are loosely matched; use the graph's own language — see describe-ontology); returns id, title, type, the start of the definition, whether a person reviewed it, and the matching words when only the material matched. Nothing found: try other words, or list-nodes to read every title."
    :inputSchema {:type "object" :properties {:query {:type "string"}
                                              :mode {:type "string" :enum ["hybrid" "semantic" "verbatim"]
                                                     :description "verbatim: the query as written, a phrase; hybrid (default): words, and meaning where this server keeps vectors; semantic: by meaning (by words where it keeps none)"}
                                              :reviewed {:type "boolean" :description "only nodes a person reviewed since they last changed"}}
                  :required ["query"]}
    :run (fn [kg {:keys [query mode reviewed]} _] (search-nodes kg (when (true? reviewed) (reviewed-fence kg)) query nil mode))}
   {:name "open-node"
    :description "One node by id: definition, every relation in both directions (in the ontology's words; a link the source does not state reads «(inferred: why)»), material in full (lists, thresholds, steps), sources, whether it is STALE (its source changed), whether a person reviewed it since it last changed, the competency questions it leaves unanswered."
    :inputSchema {:type "object" :properties {:id {:type "string"}} :required ["id"]}
    ;; an agent reads the material whole: lists, thresholds and steps live there
    :run (fn [kg {:keys [id]} _] (open-node {:kg kg :material-chars 4000} id))}
   {:name "list-edges"
    :description "Relations as «from —reads as→ to · whether a person reviewed it» lines: all of one relation (e.g. every module → store), and/or every relation touching one node, optionally only those a person reviewed. Use this instead of opening nodes one by one."
    :inputSchema {:type "object" :properties {:relation {:type "string" :description "relation id (from describe-ontology)"}
                                              :node {:type "string" :description "node id"}
                                              :reviewed {:type "boolean" :description "only relations a person reviewed since they last changed"}}}
    :run (fn [kg {:keys [relation node reviewed]} _] (list-edges kg (some-> relation not-empty keyword) (not-empty node) 200 (true? reviewed)))}
   {:name "find-cycles"
    :description "The topics that lie on a directed cycle of links (a can be reached back from itself): strongly connected components of more than one topic, and a topic linked to itself — over every relation (grounded-in aside) or one. Biggest first, each in the order its links run from its smallest id. Deterministic: the same graph, the same answer. No cycles: the links form no loop."
    :inputSchema {:type "object" :properties {:relation {:type "string" :description "only this relation (an id from describe-ontology)"}}}
    :run (fn [kg {:keys [relation]} _]
           (let [rel (some-> relation not-empty keyword)]
             (if (and rel (nil? (profile/relation (fold/profile kg) rel)))
               (str "no relation " (profile/qname rel) " in this ontology (see describe-ontology)")
               (cycles-text #(title kg %) (kg-cycles kg rel 2000)))))}
   {:name "check-model"
    :description "The ontology check: whether its value types, interfaces and types' field declarations calculate, and for each problem the design principle it breaks and how to fix it. Computed, never a model's opinion. Call it before and after changing an ontology."
    :inputSchema {:type "object" :properties {}}
    :run (fn [kg _ _] (check-model kg))}
   {:name "check-cqs"
    :description "The competency questions and what the graph does NOT answer yet: per question how many nodes were asked, how many answer, which are silent; relations no question needs. Computed from the graph, never a model's opinion."
    :inputSchema {:type "object" :properties {}}
    :run (fn [kg _ _] (check-cqs kg))}
   ;; conversations live beside the graph on the server (`:conversations?`): its
   ;; `conversations` in the context — (fn [{:keys [status node node-ids q scope id]}] → [conversation …]).
   ;; scope view: the in-app assistant sends the map's node ids as `node-ids` (MCP has no view)
   {:name "list-conversations" :conversations? true
    :description "What people discuss about the graph (a node, a link, the graph…): what each is on, status, first message; open ones by default. Questions a reading could not settle wait here. Use it for «what is still open», and before asking a person what was asked."
    :inputSchema {:type "object" :properties {:status {:type "string" :enum ["open" "resolved" "all"] :description "open (default), resolved, or all"}
                                              :node {:type "string" :description "only those on this node"}
                                              :query {:type "string" :description "words in them"}
                                              :scope {:type "string" :enum ["graph" "view"] :description "graph (default); view: the map's nodes"}}}
    :run (fn [_ {:keys [status node query scope node-ids]} {:keys [conversations]}]
           (let [st (or (#{"open" "resolved" "all"} status) "open")
                 view? (= "view" scope)]
             (str (when (and view? (not (sequential? node-ids))) "no view is on: the whole graph\n")
                  (conversations-text (conversations {:status st :node (not-empty node) :q (not-empty query)
                                                      :node-ids (when view? node-ids)})
                                      st))))}
   {:name "search-conversations" :conversations? true
    :description "Conversations by words and meaning, best first: why each matched, its best message. «Was X discussed?»"
    :inputSchema {:type "object" :properties {:query {:type "string"}
                                              :status {:type "string" :enum ["open" "resolved" "all"] :description "default all"}
                                              :scope {:type "string" :enum ["graph" "view" "all"] :description "graph (default); view: the map's nodes; all: every graph"}}
                  :required ["query"]}
    :run (fn [_ {:keys [query status scope node-ids]} {:keys [conversations]}]
           (let [st (or (#{"open" "resolved" "all"} status) "all")
                 view? (= "view" scope)]
             (if (str/blank? (str query))
               "say what to find"
               (str (when (and view? (not (sequential? node-ids))) "no view is on: the whole graph\n")
                    (conversations-text (conversations {:status st :q (str query) :scope (when (= "all" scope) "all")
                                                        :node-ids (when view? node-ids)})
                                        st (= "all" scope))))))}
   {:name "open-conversation" :conversations? true
    :description "One conversation by id (list-conversations): every message, who and when, its source passage, how it was resolved."
    :inputSchema {:type "object" :properties {:id {:type "string"}} :required ["id"]}
    :run (fn [_ {:keys [id]} {:keys [conversations]}]
           (if-let [c (first (conversations {:id (str id)}))] (conversation-text c) (str "no conversation " id)))}
   ;; an alias (`:alias?`): agents' prompts written before 2026-12-16 name it; the app's assistant is not offered it
   {:name "list-questions" :conversations? true :alias? true
    :description "The same as list-conversations: the open ones (all with answered: true)."
    :inputSchema {:type "object" :properties {:answered {:type "boolean" :description "also the resolved ones"}}}
    :run (fn [_ {:keys [answered]} {:keys [conversations]}]
           (let [st (if (true? answered) "all" "open")] (conversations-text (conversations {:status st}) st)))}
   ;; only with --sources: a tool that cannot act is not offered
   {:name "read-source" :sources? true
    :description "The passage of the source document a node was written from: around the node's quote, or around `query` (words to find in that document). Use it when the node's material lacks a detail — dates, amounts, systems, exceptions — the document has it."
    :inputSchema {:type "object" :properties {:id {:type "string" :description "node id"}
                                              :query {:type "string" :description "optional words to find in the node's source"}
                                              :chars {:type "number" :description "how much text (default 3000, up to 12000)"}}
                  :required ["id"]}
    :run (fn [kg {:keys [id query chars]} {:keys [texts]}] (read-source kg texts id (not-empty query) chars))}
   {:name "search-sources"
    :sources? true
    :description "Search the full text of the graph's source documents (word endings loosely matched): the best passages, each with the nodes written from it. For details the nodes do not carry."
    :inputSchema {:type "object" :properties {:query {:type "string"}} :required ["query"]}
    :run (fn [kg {:keys [query]} {:keys [texts]}] (search-sources kg texts query))}
   {:name "validate-json" :output :json
    :description (str "Check JSON against the graph's ontology BEFORE writing it — nodes and edges as a patch sends them, or objects of one type "
                      "(an object's keys are the type's fields): every problem of every item, each with its field, a rule code (required, kind, "
                      "min, max, pattern, enum, unknown-field, unknown-type, unknown-relation, relation-not-allowed, too-many-links, identity-taken, …) "
                      "and why; link minima not met come back as gaps, never as problems. The same check a write meets; nothing is written. "
                      "Against this graph, edges may reach its nodes (by id or {type, key}) and its links and identities count; "
                      "with \"ontology\", against that ontology alone. Answers JSON: {ok, items: [{ref, id?, ok, problems}], gaps?}.")
    :inputSchema {:type "object"
                  :properties {:ontology {:type "string" :description "an ontology graph's URN: check against it alone, edges only among the nodes sent"}
                               :nodes {:type "array" :description "nodes as a patch sends them: {\"id\" (or the type's identity in properties), \"type\", \"title\", \"properties\": {…}}"
                                       :items {:type "object"}}
                               :edges {:type "array" :description "edges as a patch sends them: {\"from\", \"relation\", \"to\", \"properties\"} — an end a node id or {\"type\", \"key\"}"
                                       :items {:type "object"}}
                               :type {:type "string" :description "with object or objects: the node type they are checked against"}
                               :object {:type "object" :description "one object: its keys are the fields of a node of `type`"}
                               :objects {:type "array" :items {:type "object"} :description "several objects of `type`"}}}
    :run (fn [kg args _] (validate-json kg args))}
   {:name "get-schema" :output :json
    :description (str "The graph's ontology as ONE JSON Schema document (draft 2020-12) to validate a patch locally before sending it: "
                      "$defs/node and $defs/edge check each node by its type and each edge by its relation — and the relation's domain and "
                      "range for ends named {type, key}; `types` holds each type's properties as a new node meets them (required included), "
                      "`relations` each relation's with its link rules (x-rules). What only validate-json checks is in its description. "
                      "Versioned: x-version (also in $id) changes exactly when the ontology does — send the one you hold as `version` "
                      "and an unchanged schema answers {unchanged: true, version}.")
    :inputSchema {:type "object"
                  :properties {:version {:type "string" :description "the x-version of the schema you hold: unchanged, it is not sent again"}}}
    :run (fn [kg args _] (get-schema kg args))}]))
