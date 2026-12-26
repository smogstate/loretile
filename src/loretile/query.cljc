(ns loretile.query
  "Views as QUERIES (wiki/Views.md § Queries, 2026-12-19): a view's
   definition is text in a read-only subset of Cypher / ISO GQL — patterns of
   nodes and typed links, a WHERE, a RETURN — read here, checked against the
   graph's ontology, and turned into a PLAN: plain data saying what to
   compute, no database in it. A backend turns the plan into its own query
   (the server's SQLite: loretile.server.query-sql); a second database is a
   second backend of the same plan. Shared by the browser (the editor's
   colours and checks) and the server (the step `query`).

     MATCH (s:Service)-[:calls*1..3]->(t)
     WHERE s.team = \"alpha\" AND NOT t.reviewed
     RETURN s, t

   The subset: MATCH (several, and comma-separated patterns, each sharing a
   node with what came before); node patterns (v:Type|Other {field: value});
   links -[r:rel|other *min..max {field: value}]-> <-[…]- -[…]- (a range at
   most `max-hops`; * alone 1..3); WHERE with = <> != < <= > >=, IN [..],
   IS [NOT] NULL, STARTS WITH, ENDS WITH, CONTAINS, v:Type, NOT AND OR,
   brackets, a yes/no property alone; a date-time field compared with now(),
   date(\"…\") or datetime(\"…\"), ± duration(\"P2D\"); RETURN [DISTINCT] vars | *; ORDER BY;
   SKIP; LIMIT. A name is a type, an interface (its types), a relation, a
   field — by id or title, any case. No writes: nothing here can change a
   graph (CREATE / SET / DELETE are not in the grammar).

   Built-in properties of every node: title, id, reviewed."
  (:require [clojure.string :as str]
            [instaparse.core :as insta]
            [loretile.profile :as profile]
            [loretile.typing :as typing]))

(def max-hops "A variable-length link's longest reach." 6)
(def max-length
  "A query's or a view's text, at most: room for a view that names its nodes — 2 000 ids
   read in ~0.3 s (2026-12-20) — while a reading still ends in a bounded time."
  64000)
(def max-words
  "The words, values and signs of one text (commas aside), at most: the reader's time and
   memory grow with each, and 57 KB of conditions held a whole server for minutes
   (2026-12-25). Room for 2 000 nodes named and 49 steps more."
  4000)
(def max-conditions
  "AND, OR, NOT, EXISTS, «|» and opening brackets in one text, at most: SQLite takes a
   condition 1 000 deep, and each is the dearest thing there is to read."
  300)
(def max-depth "Brackets open at once, at most: a request's stack ended at some 400." 50)
(def max-word "The length of one value or name, at most: Java's regular expressions overflow on some 3 000." 1000)
(def max-pattern "A LIKE pattern's length, at most: the database cannot stop inside one comparison, and 990 letters took 80 ms a node." 100)
(def max-problems "Problems told of one text, at most: each may search the whole ontology for the name meant." 20)
(def max-parts "A view's parts (UNION / EXCEPT / INTERSECT), at most: as many as a recipe has steps." 50)
(def max-limit "Rows a query may ask for (LIMIT), at most." 10000)

(def messages
  "Every problem a query or a filter can have: key → its English text, the
   values put in by name ({var} …). A problem is {:msg (the English) :key
   :args}; the app words it as `:q/<key>` (i18n_ui, ru/de/en — i18n-check
   reads this table), servers, agents and logs read :msg."
  {:too-long "longer than {max} characters"
   :too-many-words "more than {max} words, values and signs"
   :too-many-conditions "more than {max} conditions (AND, OR, NOT, brackets)"
   :too-deep "brackets nested more than {max} deep"
   :long-word "a value or a name here has at most {max} characters"
   :long-pattern "a LIKE pattern has at most {max} characters"
   :too-many-parts "a view joins at most {max} queries"
   :empty-query "an empty query: MATCH (n) RETURN n"
   :empty-filter "an empty filter: team = \"alpha\""
   :reserved-word "«{word}» is a word of the language: a field or a name so called is written `{word}`"
   :long-number "a number here has at most 9 digits"
   :cannot-read "cannot read on from «{at}»"
   :ends-early "it breaks off: finish it"
   ;; {expected} the English list; {tokens} the same without «a name or a value»
   :cannot-read-expected "cannot read on from «{at}» — expected {expected}"
   :cannot-read-expected-name "cannot read on from «{at}» — expected {expected}"
   :cannot-read-name "cannot read on from «{at}» — expected {expected}"
   :reviewed-yes-no "reviewed is yes or no"
   :no-field "«{var}» has no field «{field}»"
   :no-field-has "«{var}» has no field «{field}» — it has: {has}"
   :no-field-bare "«{var}» has no field «{field}» (a value is quoted: \"{field}\")"
   :no-field-has-bare "«{var}» has no field «{field}» — it has: {has} (a value is quoted: \"{field}\")"
   ;; a filter's own node is unnamed: «n» is never shown
   :filter-no-field "no field «{field}»"
   :filter-no-field-has "no field «{field}» — fields here: {has}"
   :filter-no-field-bare "no field «{field}» (a value is quoted: \"{field}\")"
   :filter-no-field-has-bare "no field «{field}» — fields here: {has} (a value is quoted: \"{field}\")"
   :filter-cannot-read "cannot read on from «{at}» — a filter is a condition: field = \"value\", joined by AND / OR"
   :did-you-mean "did you mean «{name}»?"
   :link-no-field "the link has no field «{field}»"
   :link-no-field-has "the link has no field «{field}» — it has: {has}"
   :field-text "«{field}» is text, not {value}"
   :field-number "«{field}» is number, not {value}"
   :field-yes-no "«{field}» is yes-no, not {value}"
   :not-text "«{field}» is not text: LIKE, STARTS WITH, ENDS WITH and CONTAINS read text"
   :not-a-list "«{field}» is not a list: «'x' IN {field}» asks a list; a single value is compared with ="
   :is-a-list "«{field}» is a list: «'x' IN {field}» asks whether it holds a value"
   :field-no-order "«{field}» is yes or no: it has no order"
   :not-in-enum "«{field}» is one of {enum} — not {value}"
   :unjoined "every pattern must share a node with the ones before it (nothing joins «{vars}» to them)"
   :exists-outer-typed "inside EXISTS, «{var}» is the node from outside: give its type and fields in its MATCH"
   :no-type "no type «{type}» in the ontology — it has: {has}"
   :no-type-here "no type «{type}» in the ontology"
   :types-clash "«{var}» is given types that cannot both hold"
   :no-relation "no relation «{rel}» in the ontology — it has: {has}"
   :range-min "a link's range starts at 1 at least: *1..3"
   :range-max "a link reaches at most {max} steps: *1..{max}"
   :range-empty "a range from {min} to {max} is empty"
   :range-props "a link of several steps takes no {field: value}"
   :link-steps "«{var}» is a link of several steps: it has no fields"
   :link-no-builtin "a link has no {field}: «{var}.{field}»"
   :not-in-match "«{var}» is not in any MATCH"
   :whose-field "«{field}»: say whose field it is — v.{field}"
   :type-by-name "type is compared with a type's name: type = Service"
   :type-ops "type is compared with =, <> or IN"
   :type-in-names "IN lists types' names for type"
   :quote-in-list "«{word}» in a list: a value is quoted, \"{word}\""
   :type-null "every node has a type: type IS NULL never holds"
   :yes-no-order "yes / no has no order"
   :in-list-field "IN after a value names a list field: 'x' IN n.tags"
   :exists-start "EXISTS { … } starts from a node outside it: EXISTS { (s)-[:reads]->() }"
   :exists-one-step "inside EXISTS a link is one step: no *range"
   :no-procedure "no procedure «{proc}» — CALL {procs}"
   ;; {takes} the English list of arguments; {need} {most} how many
   :call-arity "{proc}(…) takes {takes}"
   ;; {what} the English name of argument number {n}
   :call-arg-text "{proc}(…): {what} is text, not {value}"
   :call-arg-number "{proc}(…): {what} is number, not {value}"
   :call-arg-yes-no "{proc}(…): {what} is yes-no, not {value}"
   :yield-used "YIELD a new name: «{var}» is already used"
   :link-in-table "«{var}» is a link or a path: in a table, return its nodes or its fields"
   :labels-node "labels(…) takes a node: «{var}» is not one"
   :count-link "«{var}» is a link or a path: count(*) counts the rows"
   :agg-field "{agg}(…) takes a field: {agg}(n.price)"
   :agg-number "{agg}(…) adds numbers: «{field}» is not a number"
   :order-link "ORDER BY «{var}»: a link or a path has no order — order by a field"
   :second-call "«{var}» comes from a second CALL: join it to the others by a pattern, MATCH (a)-[…]-({var})"
   :field-quote "a field name cannot hold a double quote: {field}"
   :return-nothing "RETURN names nothing to show"
   :limit-max "LIMIT at most {max}"
   :order-count "ORDER BY a count needs the count in RETURN"
   ;; relative time: now(), date(…), datetime(…) ± duration(…)
   :duration-months "{value}: months and years differ in length — a duration counts weeks, days, hours, minutes, seconds: P30D"
   :bad-duration "{value} is no duration: P2D, PT12H, P1W, P1DT12H"
   :bad-date "{value} is no date: date(\"2026-12-01\")"
   :bad-datetime "{value} is no date and time: datetime(\"2026-12-01T10:00:00Z\")"
   :time-not-field "now(), date(…) and datetime(…) are compared with a date-time field: r.started < now() - duration(\"P2D\")"
   :not-date-time "«{field}» is not a date-time: now(), date(…) and datetime(…) are compared with a date-time field"
   :table-alone "a table (counts, fields) answers alone: it is joined to no other part by UNION, EXCEPT or INTERSECT"})

(defn- problem
  "Problem `k` with values `args` ({\"{name}\" value}) → {:msg :key :args}."
  [k args]
  (let [args (into {} (map (fn [[a v]] [a (str v)])) args)]
    {:msg (str/replace (messages k) #"\{[a-z-]+\}" #(get args % %)) :key k :args args}))

;; `view` stands FIRST: instaparse lets blanks trail only the first rule. While `query` was
;; first, each part ended both before and after the blank behind it, so the work doubled
;; with every part (20 parts, 1 KB: a full heap — 2026-12-25). And no ordered choice «/»
;; where the alternatives never overlap: it is tried only once ALL else has been explored.
(def ^:private grammar
  "view = query (setop query)*
   query = (match | call)+ return order? skip? limit?
   setop = 'UNION' | 'EXCEPT' | 'INTERSECT'
   call = <'CALL'> name <'('> (value (<','> value)*)? <')'> <'YIELD'> var where?
   match = <'MATCH'> patterns where?
   where = <'WHERE'> expr
   patterns = pattern (<','> pattern)*
   pattern = (var <'='>)? node (rel node)*
   node = <'('> var? labels? props? <')'>
   labels = <':'> name (<'|'> name)*
   rel = out | in | both
   out = <'-'> body? <'->'>
   in = <'<-'> body? <'-'>
   both = <'-'> body? <'-'>
   body = <'['> var? types? range? props? <']'>
   types = <':'> name (<'|'> name)*
   range = <'*'> (exact | between)?
   exact = int
   between = lo? <'..'> hi?
   lo = int
   hi = int
   props = <'{'> (prop (<','> prop)*)? <'}'>
   prop = name <':'> value
   return = <'RETURN'> distinct? (star | items)
   distinct = <'DISTINCT'>
   star = <'*'>
   items = item (<','> item)*
   item = (agg | labelsfn | propref | var) (<'AS'> name)?
   agg = aggname <'('> (aggstar | distinct? (propref | var)) <')'>
   aggname = 'COUNT' | 'SUM' | 'AVG' | 'MIN' | 'MAX'
   aggstar = <'*'>
   labelsfn = <'LABELS'> <'('> var <')'>
   order = <'ORDER'> <'BY'> key (<','> key)*
   key = (agg | labelsfn | propref | var | value) dir?
   dir = 'ASC' | 'DESC' | 'ASCENDING' | 'DESCENDING'
   skip = <'SKIP'> int
   limit = <'LIMIT'> int
   expr = or
   or = and (<'OR'> and)*
   and = neg (<'AND'> neg)*
   neg = negated | <'('> expr <')'> | test
   negated = <'NOT'> neg
   <test> = exists | cmp | inlist | notinlist | isnull | notnull | starts | ends | contains | like | notlike | labeltest | bare
   exists = <'EXISTS'> <'{'> <'MATCH'>? patterns where? <'}'>
   cmp = operand op operand | operand op time | time op operand
   time = (now | date | datetime) (sign duration)?
   now = <'NOW'> <'('> <')'>
   date = <'DATE'> <'('> string <')'>
   datetime = <'DATETIME'> <'('> string <')'>
   duration = <'DURATION'> <'('> string <')'>
   sign = '+' | '-'
   op = '=' | '<>' | '!=' | '<=' | '>=' | '<' | '>'
   inlist = operand <'IN'> (list | propref | field)
   notinlist = operand <'NOT'> <'IN'> list
   list = <'['> (elem (<','> elem)*)? <']'> | <'('> (elem (<','> elem)*)? <')'>
   <elem> = value | field
   isnull = operand <'IS'> <'NULL'>
   notnull = operand <'IS'> <'NOT'> <'NULL'>
   starts = operand <'STARTS'> <'WITH'> string
   ends = operand <'ENDS'> <'WITH'> string
   contains = operand <'CONTAINS'> string
   like = operand <'LIKE'> string
   notlike = operand <'NOT'> <'LIKE'> string
   labeltest = var labels
   bare = propref | field
   <operand> = propref | value | field
   propref = var <'.'> name
   <value> = string | number | true | false | null
   string = #'\"(?:[^\"\\\\]|\\\\.)*\"' | #\"'(?:[^'\\\\]|\\\\.)*'\"
   number = #'-?[0-9]{1,15}(?:\\.[0-9]{1,15})?'
   true = <'TRUE'>
   false = <'FALSE'>
   null = <'NULL'>
   var = ident
   field = ident
   ident = #'IDENT' | #'`(?:[^`]|``)+`'
   name = #'[A-Za-z\\u0400-\\u04FF_][A-Za-z0-9\\u0400-\\u04FF_]*(?:-[A-Za-z0-9\\u0400-\\u04FF_]+)*(?:/[A-Za-z\\u0400-\\u04FF_][A-Za-z0-9\\u0400-\\u04FF_]*(?:-[A-Za-z0-9\\u0400-\\u04FF_]+)*)?' | #'`(?:[^`]|``)+`'
   int = #'[0-9]{1,9}'
   filter = <'WHERE'>? expr")

(def reserved
  "Words a bare name cannot be (a variable, a filter's field): the language's
   own. A name after «:» or «.», a key in {…}, or anything in backticks may be any."
  #{"match" "where" "return" "and" "or" "not" "in" "is" "null" "true" "false" "order" "by" "skip" "limit"
    "distinct" "as" "exists" "call" "yield" "like" "starts" "ends" "with" "contains" "asc" "desc" "ascending" "descending"
    "union" "except" "intersect"})

(defn- any-case [w] (apply str (map (fn [c] (let [u (str/upper-case (str c)) l (str/lower-case (str c))] (if (= u l) u (str "[" u l "]")))) w)))

(def ^:private ident-re
  ;; a name, but not a reserved word standing alone (any case)
  (str "(?!(?:" (str/join "|" (map any-case (sort-by (comp - count) reserved))) ")(?![A-Za-z0-9\\u0400-\\u04FF_]))"
       "[A-Za-z\\u0400-\\u04FF_][A-Za-z0-9\\u0400-\\u04FF_]*(?:-[A-Za-z0-9\\u0400-\\u04FF_]+)*"))

(def ^:private word-end
  ;; a keyword ends where a name could not go on: «note» is a name, never NOT + «e»
  "(?![A-Za-z0-9\\u0400-\\u04FF_])")

(def ^:private parser
  ;; every keyword of the grammar ('MATCH', 'NOT' …) a regex in any case with
  ;; `word-end` after it — instaparse's :string-ci literals match a prefix of a name
  (insta/parser (-> grammar
                    (str/replace "#'IDENT'" (str "#'" ident-re "'"))
                    (str/replace #"'([A-Z]{2,})'" (fn [[_ w]] (str "#'" (any-case w) word-end "'"))))
                :string-ci true :auto-whitespace :standard))

;; --- reading: text → a tree → the plan's shape ----------------------------------------

(defn- unquote-str [s]
  (let [body (subs s 1 (dec (count s)))]
    (str/replace body (re-pattern (str "\\\\(.)")) (fn [[_ c]] (case c "n" "\n" "t" "\t" c)))))

(defn- name-of
  "A [:name s] or [:ident s] node (or [:var|:field [:ident s]]) → the name; backticks taken off."
  [[_ s]]
  (let [s (if (vector? s) (second s) s)]
    (if (str/starts-with? s "`") (str/replace (subs s 1 (dec (count s))) "``" "`") s)))
(defn- int-of [[_ s]] #?(:clj (Long/parseLong s) :cljs (js/parseInt s 10)))

(defn- value-of [[tag s]]
  (case tag
    :string (unquote-str s)
    :number #?(:clj (let [d (Double/parseDouble s)] (if (str/includes? s ".") d (long d))) :cljs (js/parseFloat s))
    :true true :false false :null nil))

(defn- props-of [p] (when p (into {} (for [[_ k v] (rest p)] [(name-of k) (value-of v)]))))
(defn- child [node tag] (some #(when (and (vector? %) (= tag (first %))) %) (rest node)))

(defn- operand [x]
  (case (first x)
    ;; a time as written — `time-of` checks and reads it
    :time (let [[[f arg] [_ sign] [_ d]] (rest x)]
            [:time {:fn (name f) :arg (some-> arg value-of) :sign sign :duration (some-> d value-of)}])
    :propref [:prop (name-of (second (second x))) (name-of (nth x 2))]
    ;; a bare name: a FIELD of a filter's node; refused in a query (`bind-fields`)
    :field [:field (name-of (second x))]
    [:val (value-of x)]))

(defn- list-item [x] (if (= :field (first x)) [:field (name-of (second x))] (value-of x)))

(def ^:dynamic ^:private *pattern* "The reader of a pattern (`tree->query` binds it)." nil)

(defn- expr-of [[tag & kids :as x]]
  (case tag
    :exists [:exists {:patterns (mapv *pattern* (rest (first kids))) :where (some-> (second kids) second expr-of)}]
    :expr (expr-of (first kids))
    (:or :and) (if (= 1 (count kids)) (expr-of (first kids)) (into [tag] (map expr-of kids)))
    :neg (expr-of (first kids))
    :negated [:not (expr-of (first kids))]
    :cmp (let [[a [_ op] b] kids] [:cmp (if (= "!=" op) "<>" op) (operand a) (operand b)])
    ;; a value IN a list literal; or IN a list-valued FIELD — the list holds it
    :inlist (if (= :list (first (second kids)))
              [:in (operand (first kids)) (mapv list-item (rest (second kids)))]
              [:has (operand (second kids)) (operand (first kids))])
    :notinlist [:not [:in (operand (first kids)) (mapv list-item (rest (second kids)))]]
    :like [:like (operand (first kids)) :pattern (value-of (second kids))]
    :notlike [:not [:like (operand (first kids)) :pattern (value-of (second kids))]]
    :isnull [:null (operand (first kids))]
    :notnull [:not [:null (operand (first kids))]]
    :starts [:like (operand (first kids)) :starts (value-of (second kids))]
    :ends [:like (operand (first kids)) :ends (value-of (second kids))]
    :contains [:like (operand (first kids)) :contains (value-of (second kids))]
    :labeltest [:label (name-of (second (first kids))) (mapv name-of (rest (second kids)))]
    :bare [:cmp "=" (operand (first kids)) [:val true]]))

(defn- ritem
  "A RETURN item or ORDER BY key: [:var v] [:prop v f] [:labels v] [:agg fn
   distinct? arg — nil for *, [:var v] or [:prop v f]] or [:val x]."
  [[tag & kids :as x]]
  (case tag
    :var [:var (name-of (first kids))]
    :propref (operand x)
    :labelsfn [:labels (name-of (second (first kids)))]
    :agg (let [[[_ fname] & more] kids arg (last more)]
           [:agg (str/lower-case fname) (boolean (some #(= :distinct (first %)) more))
            (case (first arg) :aggstar nil :var [:var (name-of (second arg))] :propref (operand arg))])
    [:val (value-of x)]))

(defn- pattern-reader
  "A reader of patterns: parse-tree pattern → {:path :elements [node rel node
   …]}, nodes {:var :labels :props}, links {:var :dir :types :min :max
   :var-length? :props}; anonymous nodes named _1, _2 … (one count per reader)."
  []
  (let [n (volatile! 0)
        anon #(str "_" (vswap! n inc))
        node (fn [x] {:var (or (some-> (child x :var) second name-of) (anon))
                      :labels (some->> (child x :labels) rest (mapv name-of))
                      :props (props-of (child x :props))})
        rel (fn [[_ [dir & [body]]]]
              (let [b (or body [:body])
                    rg (child b :range)
                    [lo hi] (cond (nil? rg) [1 1]
                                  (= 1 (count rg)) [1 3]
                                  :else (let [[k & ks] (second rg)]
                                          (if (= :exact k)
                                            (let [i (int-of (first ks))] [i i])
                                            [(some-> (child (second rg) :lo) second int-of)
                                             (some-> (child (second rg) :hi) second int-of)])))]
                {:var (some-> (child b :var) second name-of) :dir dir
                 :types (some->> (child b :types) rest (mapv name-of))
                 :min (or lo 1) :max hi :var-length? (some? rg)
                 :props (props-of (child b :props))}))]
    (fn [[_ & kids]]
      (let [[pv kids] (if (= :var (first (first kids))) [(name-of (second (first kids))) (rest kids)] [nil kids])]
        {:path pv :elements (mapv #(if (= :node (first %)) (node %) (rel %)) kids)}))))

(defn- tree->query
  "The parse tree as {:matches [{:patterns [[node rel node …]] :where} | {:call
   :where}] :return :order :skip :limit} (`pattern-reader`'s patterns)."
  [t]
  (let [pattern (pattern-reader)
        ret (child t :return)]
    (binding [*pattern* pattern]
    {:matches (vec (for [m (rest t) :when (#{:match :call} (first m))]
                     (if (= :call (first m))
                       (let [[_ nm & more] m
                             w (child m :where)
                             more (remove #(= :where (first %)) more)]
                         {:call {:proc (str/lower-case (name-of nm)) :args (mapv value-of (butlast more)) :var (name-of (second (last more)))}
                          :where (some-> w second expr-of)})
                       {:patterns (mapv pattern (rest (child m :patterns)))
                        :where (some-> (child m :where) second expr-of)})))
     :return {:distinct (some? (child ret :distinct))
              :star (some? (child ret :star))
              :items (some->> (child ret :items) rest (mapv (fn [[_ x a]] {:expr (ritem x) :as (some-> a name-of)})))}
     :order (some->> (child t :order) rest (mapv (fn [[_ o d]] [(ritem o) (if (and d (str/starts-with? (str/upper-case (second d)) "DESC")) :desc :asc)])))
     :skip (some-> (child t :skip) second int-of)
     :limit (some-> (child t :limit) second int-of)})))

(def ^:private counted
  "What `size-of` counts as a word: a value or a name in quotes exactly as the grammar takes
   it — one left open, or longer than `max-word`, is the whole rest —, a run of letters, a run
   of digits, any other sign alone. The reader starts no word INSIDE one of these («or-1=a» is
   OR and -1), so a text is never larger than counted; a name with hyphens counts for several."
  (re-pattern (str/replace "\"(?:[^\"\\\\]|\\\\.){0,N}\"|'(?:[^'\\\\]|\\\\.){0,N}'|`(?:[^`]|``){1,N}`(?!`)|[\"'`][\\s\\S]*|[A-Za-z\u0400-\u04FF_]+|[0-9]+|[^\\s,]"
                           "N" (str max-word))))

(defn- size-of
  "Text `s` counted in one quick pass, before the reader starts on it → {:problem
   when it is larger than anyone writes, :dear? is it one of the dear ones to read}."
  [s]
  (if (> (count s) max-length)
    {:problem (assoc (problem :too-long {"{max}" max-length}) :pos max-length)}
    (let [words (re-seq counted s) n (count words)
          conditions (count (filter (comp #{"and" "or" "not" "exists" "|" "(" "{"} str/lower-case) words))]
      {:dear? (or (> n 1000) (> conditions 100))
       :problem (cond (> n max-words) (problem :too-many-words {"{max}" max-words})
                      (> conditions max-conditions) (problem :too-many-conditions {"{max}" max-conditions})
                      (some #(> % max-depth) (reductions + (map #(case % ("(" "{" "[") 1 (")" "}" "]") -1 0) words))) (problem :too-deep {"{max}" max-depth})
                      (some #(> (count %) (+ max-word 2)) words) (problem :long-word {"{max}" max-word}))})))   ; its quotes aside

(defn too-big "The problem of a text (or several, joined) no reader is started on, or nil." [s] (:problem (size-of s)))

#?(:clj (defonce ^:private ^java.util.concurrent.Semaphore permits (java.util.concurrent.Semaphore. 2 true)))
(def ^:private ^:dynamic *turns?* "Does a dear text wait for its turn? (`check-now`: no.)" true)
(defn- tree-of
  "Text `s` parsed from rule `start`. A server reads two DEAR texts at a time, in the
   order they came: each holds a core and a few hundred MB for a second."
  [s start dear?]
  (let [read! #(insta/parse parser s :start start)]
    #?(:clj (if (and dear? *turns?*) (do (.acquire permits) (try (read!) (finally (.release permits)))) (read!))
       :cljs (read!))))

(defn- read-anew
  "Text `text` read from grammar rule `start` → {:tree} or {:problems [{:msg
   :pos}]} (where reading stopped, what was expected)."
  [text start empty-key]
  (let [s (str/trimr (str text))   ; only the grammar's first rule lets blanks trail
        {:keys [dear?] big :problem} (size-of s)]
    (cond
      big {:problems [big]}
      (str/blank? s) {:problems [(assoc (problem empty-key {}) :pos 0)]}
      :else
      (let [r (tree-of s start dear?)]
        (if (insta/failure? r)
          (let [{:keys [index reason]} r
                name-or-value "a name or a value"
                expected (->> reason (keep :expecting) (map #(if (string? %) (str/upper-case %) name-or-value)) distinct (take 6))
                tokens (remove #{name-or-value} expected)
                at (subs s index (min (count s) (+ index 12)))
                word (re-find #"^[A-Za-z\u0400-\u04FF_][A-Za-z0-9\u0400-\u04FF_]*(?:-[A-Za-z0-9\u0400-\u04FF_]+)*" (subs s index))
                digits (re-find #"^[0-9]+" (subs s index))]
            {:problems [(assoc (cond
                                 ;; the two readings a person most likely meant
                                 (and word (reserved (str/lower-case word))) (problem :reserved-word {"{word}" word})
                                 (and digits (> (count digits) 9)) (problem :long-number {})
                                 ;; nothing left to read: it breaks off — never «cannot read on from «»»
                                 (str/blank? at) (problem :ends-early {"{expected}" (str/join ", " tokens)})
                                 (empty? expected) (problem :cannot-read {"{at}" at})
                                 :else (problem (cond (= (count tokens) (count expected)) :cannot-read-expected
                                                      (seq tokens) :cannot-read-expected-name
                                                      :else :cannot-read-name)
                                                {"{at}" at "{expected}" (str/join ", " expected) "{tokens}" (str/join ", " tokens)}))
                               :pos index)]})
          {:tree r})))))

(def ^:private last-read (atom nil))
(defn- read-text
  "`read-anew`, the last text asked again not read again: one request checks a text, then runs it."
  [& asked]
  (let [[was r] @last-read]
    (if (= was asked) r (let [r (apply read-anew asked)] (reset! last-read [asked r]) r))))

(defn parse
  "Query `text` → {:query …} or {:problems [{:msg :pos}]} (where reading stopped)."
  [text]
  (let [{:keys [tree problems]} (read-text text :query :empty-query)]
    (if problems {:problems problems} {:query (tree->query tree)})))

(defn parse-filter
  "A FILTER's text — a condition on one node, `n`, whose fields it names
   bare (`team = \"alpha\"`) — → {:where expr} or {:problems}."
  [text]
  (let [{:keys [tree problems]} (read-text text :filter :empty-filter)]
    (if problems {:problems problems} {:where (binding [*pattern* (pattern-reader)] (expr-of (second tree)))})))

;; --- relative time ----------------------------------------------------------------------
;; A time is an INSTANT in epoch milliseconds, UTC: date(…) / datetime(…) read here
;; (a date-time without a zone is UTC, a date its midnight UTC — as SQLite reads a
;; stored one), a duration a count of milliseconds (no months or years: their
;; length varies). The plan keeps [:time :now ms] — now() plus ms, now bound by the
;; backend ONCE per run (the graph's as-of instant under Compare) — or [:time nil
;; ms], a fixed instant.

(def ^:private day-ms 86400000)

(defn- days-from-civil
  "Days since 1970-01-01 of a proleptic Gregorian date (H. Hinnant's algorithm; years ≥ 0)."
  [y m d]
  (let [y (if (<= m 2) (dec y) y)
        era (quot y 400)
        yoe (- y (* era 400))
        doy (+ (quot (+ (* 153 (+ m (if (> m 2) -3 9))) 2) 5) (dec d))
        doe (+ (* yoe 365) (quot yoe 4) (- (quot yoe 100)) doy)]
    (+ (* era 146097) doe -719468)))

(defn- parse-num [s] #?(:clj (Double/parseDouble s) :cljs (js/parseFloat s)))

(defn instant-ms
  "An ISO date or date-time (YYYY-MM-DD, optionally THH:MM[:SS[.s]] and Z or
   ±HH:MM; none: UTC) → epoch ms, or nil when it is no real one."
  [s]
  (when-let [[_ y mo d h mi sec frac zone zs zh zm]
             (re-matches #"(\d{4})-(\d{2})-(\d{2})(?:T(\d{2}):(\d{2})(?::(\d{2})(\.\d{1,9})?)?(Z|([+-])(\d{2}):(\d{2}))?)?" (str s))]
    (let [[y mo d h mi sec zh zm] (map #(if % (long (parse-num %)) 0) [y mo d h mi sec zh zm])
          leap? (and (zero? (mod y 4)) (or (pos? (mod y 100)) (zero? (mod y 400))))
          month-days (get [0 31 (if leap? 29 28) 31 30 31 30 31 31 30 31 30 31] mo 0)]
      (when (and (<= 1 mo 12) (<= 1 d month-days) (< h 24) (< mi 60) (< sec 60) (< zh 24) (< zm 60))
        (- (+ (* (days-from-civil y mo d) day-ms) (* h 3600000) (* mi 60000) (* sec 1000)
              (if frac (long (Math/round (* 1000 (parse-num (str "0" frac))))) 0))
           (* (if (= "-" zs) -1 1) (+ (* zh 3600000) (* zm 60000))))))))

(defn duration-ms
  "An ISO 8601 duration of weeks, days, hours, minutes, seconds (P2D, PT12H,
   P1DT12H, PT1.5S) → ms; :months when it counts months or years; nil when it is none."
  [s]
  (let [s (str/upper-case (str s))]
    (if-let [[_ w d h m sec] (re-matches #"P(?:(\d{1,9})W)?(?:(\d{1,9})D)?(?:T(?:(\d{1,9})H)?(?:(\d{1,9})M)?(?:(\d{1,9}(?:\.\d{1,9})?)S)?)?" s)]
      (when (and (some some? [w d h m sec]) (not (str/ends-with? s "T")))
        (long (Math/round (reduce + (map (fn [x k] (if x (* k (parse-num x)) 0)) [w d h m sec] [(* 7 day-ms) day-ms 3600000 60000 1000])))))
      (when (re-find #"^P[^T]*[YM]" s) :months))))

(defn- time-of
  "A time as read ({:fn :arg :sign :duration}) → as the plan keeps it, [:time
   :now ms] or [:time nil ms]; a misfit through `bad!`."
  [bad! {f :fn :keys [arg sign duration]}]
  (let [d (when duration
            (let [ms (duration-ms duration)]
              (case ms
                :months (do (bad! (problem :duration-months {"{value}" (pr-str duration)})) 0)
                nil (do (bad! (problem :bad-duration {"{value}" (pr-str duration)})) 0)
                ms)))
        d (if (= "-" sign) (- (or d 0)) (or d 0))]
    (if (= "now" f)
      [:time :now d]
      (let [t (when (or (= "datetime" f) (re-matches #"\d{4}-\d{2}-\d{2}" (str arg))) (instant-ms arg))]
        (when-not t (bad! (problem (if (= "date" f) :bad-date :bad-datetime) {"{value}" (pr-str arg)})))
        [:time nil (+ (or t 0) d)]))))

;; --- the ontology's words --------------------------------------------------------------

(defn vocabulary
  "What a query may name under profile `p`: {:types {id {:title :fields {name
   {:bases :enum :labels}} :open?}} :interfaces {id #{type …}} :relations {id {:label
   :fields}}} — ids as strings."
  [p]
  (let [fields (fn [fs] (reduce (fn [m {:keys [name base enum item-enum labels item-labels]}]
                                  (-> m (update-in [name :bases] (fnil conj #{}) base)
                                      (update-in [name :enum] (fnil into #{}) (concat enum item-enum))
                                      (update-in [name :labels] merge labels item-labels)))
                                {} fs))
        types (for [t (:node-types p)]
                (let [d (typing/describe p (:id t))]
                  [(profile/qname (:id t)) {:title (:label t) :fields (fields (:fields d)) :open? (not (typing/checked? p (:id t)))
                                   :interfaces (set (:interfaces d))}]))]
    {:types (into {} types)
     :interface-titles (into {} (map (fn [i] [(profile/qname (:id i)) (:label i)])) (:interfaces p))
     :interfaces (reduce (fn [m [tid {:keys [interfaces]}]] (reduce #(update %1 %2 (fnil conj #{}) tid) m interfaces))
                         (into {} (map (fn [i] [(profile/qname (:id i)) #{}])) (:interfaces p)) types)
     :relations (into {} (for [r (profile/relations p) :when (not= :grounded-in (:id r))]
                           [(profile/qname (:id r)) {:label (:label r) :fields (fields (:fields (typing/describe-relation p (:id r))))}]))}))

(defn- ci= [a b] (and a b (= (str/lower-case (str a)) (str/lower-case (str b)))))

(defn- resolve-label
  "A label → the set of type ids it stands for (a type, or an interface's
   types), or nil."
  [voc l]
  (or (some (fn [[id t]] (when (or (= id l) (ci= id l) (ci= (:title t) l)) #{id})) (:types voc))
      (some (fn [[id ts]] (when (or (ci= id l) (ci= (get-in voc [:interface-titles id]) l)) ts)) (:interfaces voc))))

(defn- resolve-rel [voc r] (some (fn [[id x]] (when (or (= id r) (ci= id r) (ci= (:label x) r)) id)) (:relations voc)))

(def builtins
  "Fields every node has: title, id, reviewed — and type, read as a label
   test (`bind-fields`) or, returned, as labels(v), unless the ontology
   declares a field named «type» (`type-field?`)."
  #{"title" "id" "reviewed" "type"})

(defn type-field?
  "Does vocabulary `voc` declare a field named «type» (then `type` is that field)?"
  [voc]
  (boolean (some #(contains? (:fields %) "type") (vals (:types voc)))))

(def procedures
  "What CALL may name: each yields NODES — computed by the graph's own
   algorithms, not by a pattern — that the query goes on from. Arguments:
   [kind what optional?]."
  {"galaxy" {:args [[:text "a node id of the galaxy (its hub or any member)"] [:yes-no "border: the nodes linked to it from outside" true]]
             :doc "the galaxy (a cluster of densely linked nodes) a node is in, most linked first"}
   "find" {:args [[:text "words to search for"] [:number "how many, at most (20)" true]
                  [:text "how: 'hybrid' (words and meaning), 'semantic' or 'verbatim'" true]]
           :doc "nodes found by words and by meaning, best first"}
   "cycles" {:args [[:text "a relation (any but grounded-in when left out)" true]]
             :doc "the nodes on a directed cycle of links"}
   "path" {:args [[:text "the node id it starts from"] [:text "the node id it ends at"]
                  [:number "the longest chain, in links (6)" true] [:text "a relation (any when left out or '')" true]
                  [:yes-no "directed: links followed only from → to" true] [:number "how many chains, at most (3)" true]]
           :doc "the nodes on the shortest chains between two nodes, chain by chain"}
   "window" {:args [[:text "the node id at its centre"]]
             :doc "the 2 000 nodes nearest a node — what the map of a big graph holds around it"}
   "conversations" {:args []
                    :doc "the nodes an open conversation is about, the latest first"}})
(def ^:private rel-arg "A procedure's argument that names a relation, by position." {"cycles" 0 "path" 3})

(defn- distance
  "Edit distance of `a` and `b`, case aside."
  [a b]
  (let [a (str/lower-case a) b (str/lower-case b)]
    (peek (reduce (fn [prev [i ca]]
                    (reduce (fn [row [j cb]]
                              (conj row (min (inc (peek row)) (inc (nth prev (inc j))) (+ (nth prev j) (if (= ca cb) 0 1)))))
                            [(inc i)] (map-indexed vector b)))
                  (vec (range (inc (count b)))) (map-indexed vector a)))))

(defn- maybe
  "«did you mean …?» for a name not found among `names` — the closest one
   within a slip (two letters, or half of a short one), else nil."
  [nm names]
  (let [[d best] (first (sort-by first (for [n names :when (<= -2 (- (count n) (count nm)) 2)] [(distance nm n) n])))]
    (when (and best (pos? d) (<= d (min 2 (max 1 (quot (count nm) 2)))))
      (problem :did-you-mean {"{name}" best}))))

(defn- kind-of [v] (cond (string? v) :text (number? v) :number (boolean? v) :yes-no))
(def ^:private base-kind {"text" :text "type-ref" :text "date-time" :text "integer" :number "number" :number "boolean" :yes-no "list" :list})

(defn- field-problems
  "Field `f` on node `var` (nil: on the link) whose possible field sets are
   `holders` ({:fields :open?} each; nil: anything) compared with values `vs`
   by `op` → problems."
  [var f holders vs op]
  (let [decls (keep #(get-in % [:fields f]) holders)
        open? (or (nil? holders) (some :open? holders))
        kinds (set (map base-kind (mapcat :bases decls)))
        enum (set (mapcat :enum decls))
        fa {"{field}" f}]
    (cond
      (and (builtins f) (not (and (= "type" f) (seq decls)))) (when (and (= "reviewed" f) (some #(not (boolean? %)) vs)) [(problem :reviewed-yes-no {})])
      (and (empty? decls) (not open?))
      (let [all (seq (sort (distinct (mapcat (comp keys :fields) holders))))]
        (keep identity
              [(problem (keyword (str (if var "no-field" "link-no-field") (when all "-has")))
                        (cond-> (assoc fa "{var}" var) all (assoc "{has}" (str/join ", " all))))
               (maybe f (concat all builtins))]))
      (empty? decls) nil
      :else (concat
             (for [v vs :when (and (some? v) (= 1 (count kinds)) (first kinds) (not= :list (first kinds)) (not= :like op) (not= (first kinds) (kind-of v)))]
               (problem (keyword (str "field-" (name (first kinds)))) (assoc fa "{value}" (pr-str v))))
             (when (and (= :like op) (not (contains? kinds :text))) [(problem :not-text fa)])
             (when (and (= :has op) (not (some #{"list"} (mapcat :bases decls)))) [(problem :not-a-list fa)])
             (when (and (= "=" op) (some #{"list"} (mapcat :bases decls)) (some some? vs)) [(problem :is-a-list fa)])
             (when (and (#{"<" "<=" ">" ">="} op) (= #{:yes-no} kinds)) [(problem :field-no-order fa)])
             (when (#{"=" "<>" :in} op)
               (for [v vs :when (and (string? v) (seq enum) (not (contains? enum v)))
                     ;; a value's LABEL typed for it (any language): the code it names, suggested
                     :let [labels (apply merge (keep :labels decls))
                           named (some (fn [[code l]] (when (some #(ci= % v) (if (map? l) (vals l) [l])) (str code))) labels)]
                     p [(problem :not-in-enum (assoc fa "{enum}" (str/join ", " (sort enum)) "{value}" (pr-str v)))
                        (if named (problem :did-you-mean {"{name}" named}) (maybe v (map str enum)))]
                     :when p]
                 p))))))

(defn- expr-vars [x]
  (cond (and (vector? x) (= :prop (first x))) #{(second x)}
        (and (vector? x) (= :label (first x))) #{(second x)}
        (sequential? x) (into #{} (mapcat expr-vars) x)
        :else #{}))

(defn- read-patterns!
  "Patterns `patterns` read into the volatiles of `acc` ({:nodes :rels :paths
   :seen}), every problem through `bad!`. `outer` (inside EXISTS): the node
   names bound outside — referred to, never re-typed here; noted in :used."
  [voc bad! acc patterns outer]
  (let [{:keys [nodes rels paths seen used]} acc]
    (doseq [{:keys [path elements]} patterns]
      (let [node-vars (map :var (take-nth 2 elements))]
        (when (and (seq @seen) (not-any? @seen node-vars))
          (bad! (problem :unjoined {"{vars}" (str/join ", " (remove #(str/starts-with? % "_") node-vars))})))
        (vswap! seen into node-vars))
      (let [steps (volatile! [])]
        (doseq [[i el] (map-indexed vector elements)]
          (if (even? i)
            (let [{v :var ls :labels ps :props} el]
              (if (contains? outer v)
                (do (vswap! used conj v)
                    (when (or (seq ls) (seq ps)) (bad! (problem :exists-outer-typed {"{var}" v}))))
                (let [ts (when (seq ls) (let [rs (map #(resolve-label voc %) ls)]
                                          (doseq [[l r] (map vector ls rs) :when (nil? r)]
                                            (bad! (problem :no-type {"{type}" l "{has}" (str/join ", " (sort (concat (keys (:types voc)) (keys (:interfaces voc)))))})
                                                  (maybe l (concat (keys (:types voc)) (keep :title (vals (:types voc))) (keys (:interfaces voc))))))
                                          (reduce into #{} (remove nil? rs))))
                      prev (get @nodes v)
                      ts (if (and ts (:types prev))
                           (let [both (into #{} (filter (:types prev)) ts)]
                             (when (empty? both) (bad! (problem :types-clash {"{var}" v})))
                             both)
                           (or ts (:types prev)))]
                  (vswap! nodes assoc v (cond-> {:types ts :props (merge (:props prev) ps)} (:call prev) (assoc :call (:call prev))))))
              (vswap! steps conj [:node v]))
            (let [{:keys [var dir types min max var-length? props]} el
                  [from to] (let [a (:var (nth elements (dec i))) b (:var (nth elements (inc i)))] (if (= :in dir) [b a] [a b]))
                  rids (when (seq types) (let [rs (map #(resolve-rel voc %) types)]
                                           (doseq [[t r] (map vector types rs) :when (nil? r)]
                                             (bad! (problem :no-relation {"{rel}" t "{has}" (str/join ", " (sort (keys (:relations voc))))})
                                                   (maybe t (concat (keys (:relations voc)) (keep :label (vals (:relations voc)))))))
                                           (vec (distinct (remove nil? rs)))))
                  max (if (and var-length? (nil? max)) max-hops max)]
              (when (< min 1) (bad! (problem :range-min {})))
              (when (and max (> max max-hops)) (bad! (problem :range-max {"{max}" max-hops})))
              (when (and max (< max min)) (bad! (problem :range-empty {"{min}" min "{max}" max})))
              (when (and var-length? (seq props)) (bad! (problem :range-props {})))
              (vswap! steps conj [:rel (count @rels)])
              (vswap! rels conj {:var var :from from :to to :dir (if (= :both dir) :both :out) :types rids
                                 :min min :max (clojure.core/max min (or max min)) :props props}))))
        (when (and path paths) (vswap! paths assoc path @steps))))))

(defn- fresh-acc [] {:nodes (volatile! {}) :rels (volatile! []) :paths (volatile! {}) :seen (volatile! #{}) :used (volatile! #{})})

(defn- scope
  "What names mean where an expression is read: {:nodes :rels} → fns."
  [voc nodes rels]
  (let [rel-vars (into {} (keep-indexed (fn [i r] (when (:var r) [(:var r) i]))) rels)]
    {:nodes nodes :rels rels :rel-vars rel-vars
     :holders (fn [v] (if-let [ts (get-in nodes [v :types])] (map #(get-in voc [:types %]) ts) (when (seq (:types voc)) (vals (:types voc)))))
     :rel-holders (fn [i] (when-let [ts (:types (nth rels i))] (map #(get-in voc [:relations %]) ts)))}))

(defn- prop-problems [{:keys [nodes rels rel-vars holders rel-holders]} [_ v f :as o] vs op]
  (cond (contains? nodes v) (cond->> (field-problems v f (holders v) vs op)
                              (:bare (meta o)) (map #(if (#{:no-field :no-field-has} (:key %)) (problem (keyword (str (name (:key %)) "-bare")) (:args %)) %)))
        (contains? rel-vars v) (let [r (nth rels (rel-vars v))]
                                 (cond (not= (:min r) (:max r) 1) [(problem :link-steps {"{var}" v})]
                                       ;; a link has its own fields and «reviewed», no title, id or type of its own
                                       (#{"title" "id" "type"} f) [(problem :link-no-builtin {"{var}" v "{field}" f})]
                                       (= "reviewed" f) nil
                                       :else (field-problems v f (rel-holders (rel-vars v)) vs op)))
        :else [(problem :not-in-match {"{var}" v})]))

(defn- time-problems
  "A time compared with operand `o` in scope `sc` → problems: only a
   date-time field takes one (a field the ontology does not declare, on an
   open type, is read as a date-time — anything else there is unknown)."
  [sc [k v f]]
  (if (not= :prop k)
    [(problem :time-not-field {})]
    (let [holders (cond (contains? (:nodes sc) v) ((:holders sc) v)
                        (contains? (:rel-vars sc) v) ((:rel-holders sc) ((:rel-vars sc) v)))
          bases (set (mapcat :bases (keep #(get-in % [:fields f]) holders)))]
      (when (or (and (builtins f) (empty? bases)) (and (seq bases) (not= #{"date-time"} bases)))
        [(problem :not-date-time {"{field}" f})]))))

(defn- inline-problems [voc bad! {:keys [nodes rels] :as sc}]
  (doseq [[v {:keys [props]}] nodes [f x] props]
    (apply bad! (field-problems v f ((:holders sc) v) [x] "=")))
  (doseq [[i {:keys [props min max]}] (map-indexed vector rels) [f x] props :when (= 1 min max)]
    (apply bad! (field-problems nil f ((:rel-holders sc) i) [x] "="))))

(defn- bind-fields
  "Condition `x` with its bare names bound and `type` read: a bare name is a
   field of node `implicit` (a filter's `n`; a query has none: named, the
   problem says whose); `v.type = Name` / `<>` / `IN (…)` is a label test —
   the right side a type's name, bare or quoted; `type` compared any other
   way is refused. Every problem through `bad!`. `type-field?`: the
   ontology declares a field named «type» — then `type` is THAT field (a
   type test is written v:Type), never the built-in."
  [x implicit bad! & [type-field?]]
  (let [bind (fn [o & [value-place?]]
                (if (= :field (first o))
                       (if implicit
                         ;; marked: a bare word where a VALUE goes (the right of field = …) that is no field was most likely meant as one
                         (with-meta [:prop implicit (second o)] {:bare (boolean value-place?)})
                         (do (bad! (problem :whose-field {"{field}" (second o)})) [:val nil]))
                       o))
        type? (fn [o] (and (not type-field?) (= :prop (first o)) (= "type" (nth o 2))))
        type-name (fn [o] (cond (and (vector? o) (#{:field} (first o))) (second o)
                                (and (vector? o) (= :val (first o)) (string? (second o))) (second o)
                                (string? o) o))]
    ((fn walk [[tag a b c :as x]]
       (case tag
         (:and :or) (into [tag] (map walk (rest x)))
         :not [:not (walk a)]
         :exists [:exists (update a :where #(when % (walk %)))]
         ;; [:cmp op left right]
         ;; the side that is `type` decides first: the other side is then a type's NAME, never bound as a field
         :cmp (let [type-of (fn [o] (cond (type? o) (second o)
                                          (and implicit (not type-field?) (= [:field "type"] o)) implicit))
                    [v other] (cond (type-of b) [(type-of b) c] (type-of c) [(type-of c) b])]
                (if v
                  (let [nm (type-name other)]
                    (cond (nil? nm) (do (bad! (problem :type-by-name {})) x)
                          (= "=" a) [:label v [nm]]
                          (= "<>" a) [:not [:label v [nm]]]
                          :else (do (bad! (problem :type-ops {})) x)))
                  [:cmp a (bind b) (bind c (#{:field :prop} (first b)))]))
         :in (let [o (bind a)]
               (if (type? o)
                 [:label (second o) (vec (keep #(or (type-name %) (do (bad! (problem :type-in-names {})) nil)) b))]
                 [:in o (vec (keep #(if (vector? %) (do (bad! (problem :quote-in-list {"{word}" (second %)})) nil) %) b))]))
         :null (let [o (bind a)] (when (type? o) (bad! (problem :type-null {}))) [:null o])
         ;; [:has list-field value]
         :has [:has (bind a) (bind b)]
         :like (let [o (bind a)] (when (type? o) (bad! (problem :type-ops {}))) [:like o b c])
         x))
     x)))

(defn- check-expr
  "Condition `x` checked in scope `sc` (every problem through `bad!`) → as the
   plan keeps it: types resolved; EXISTS { … } read as a sub-plan {:nodes
   (its own) :rels :outer (the names from outside it uses) :where}."
  [voc bad! sc x]
  ((fn walk [[tag a b c :as x]]
     (case tag
       (:and :or) (into [tag] (map walk (rest x)))
       :not [:not (walk a)]
       :label (do (when-not (contains? (:nodes sc) a) (bad! (problem :not-in-match {"{var}" a})))
                  (let [rs (map #(resolve-label voc %) b)]
                    (doseq [[l r] (map vector b rs) :when (nil? r)] (bad! (problem :no-type-here {"{type}" l})))
                    [:label a (reduce into #{} (remove nil? rs))]))
       ;; [:cmp op left right]
       :cmp (do (doseq [[o other] [[b c] [c b]] :when (= :prop (first o))]
                  (apply bad! (prop-problems sc o (when (= :val (first other)) [(second other)]) a)))
                (when (and (#{"<" "<=" ">" ">="} a) (some #(and (= :val (first %)) (boolean? (second %))) [b c]))
                  (bad! (problem :yes-no-order {})))
                ;; a time: read into the plan's instant, compared only with a date-time field
                (if-let [[t o] (cond (= :time (first b)) [b c] (= :time (first c)) [c b])]
                  (do (apply bad! (time-problems sc o))
                      (let [pt (time-of bad! (second t))] (if (= t b) [:cmp a pt c] [:cmp a b pt])))
                  x))
       :in (do (when (= :prop (first a)) (apply bad! (prop-problems sc a b :in))) x)
       :null (do (when (= :prop (first a)) (apply bad! (prop-problems sc a nil :null))) x)
       :has (do (if (= :prop (first a))
                  (apply bad! (prop-problems sc a nil :has))
                  (bad! (problem :in-list-field {})))
                (when (= :prop (first b)) (apply bad! (prop-problems sc b nil "=")))
                x)
       :like (do (when (= :prop (first a)) (apply bad! (prop-problems sc a [c] :like)))
                 (when (and (= :pattern b) (> (count c) max-pattern)) (bad! (problem :long-pattern {"{max}" max-pattern})))
                 x)
       :exists (let [{:keys [patterns where]} a
                     acc (fresh-acc)
                     outer (set (keys (:nodes sc)))
                     _ (vswap! (:seen acc) into outer)
                     _ (read-patterns! voc bad! acc patterns outer)
                     inner @(:nodes acc) rels @(:rels acc)
                     isc (scope voc (merge (:nodes sc) inner) rels)]
                 (when (empty? @(:used acc)) (bad! (problem :exists-start {})))
                 (when (some #(not= 1 (:min %) (:max %)) rels) (bad! (problem :exists-one-step {})))
                 (inline-problems voc bad! (scope voc inner rels))
                 [:exists {:nodes inner :rels rels :outer @(:used acc) :where (when where (check-expr voc bad! isc where))}])))
   x))

(defn- item-name [[k a b c]]
  (case k
    :var a :prop (str a "." b) :labels (str "labels(" a ")") :val (pr-str a)
    :agg (str b "(" (when (true? c) "DISTINCT ") (if (nil? c) "*" (item-name c)) ")")
    (str k)))

(defn- agg-name [[_ f d arg]] (str f "(" (when d "DISTINCT ") (if arg (item-name arg) "*") ")"))

(defn- judged
  "What `(f bad!)` answers — or, had it any problem to tell through `bad!`,
   {:problems}: all of them, stopped at `max-problems`."
  [f]
  (let [found (volatile! [])
        bad! (fn [& ms]
               (vswap! found into (comp (remove nil?) (take max-problems)) ms)
               (when (<= max-problems (count @found)) (throw (ex-info "enough problems" {::enough true}))))
        r (try (f bad!) (catch #?(:clj clojure.lang.ExceptionInfo :cljs ExceptionInfo) e (when-not (::enough (ex-data e)) (throw e))))]
    (if (seq @found) {:problems (vec (distinct @found))} r)))

(defn- check-query
  "A read query (`parse`'s :query) verified against vocabulary `voc`, its
   problems through `bad!` (`judged`) → {:plan} — `check`'s body."
  [query voc bad!]
      (let [acc (fresh-acc)
            calls (volatile! [])]
        (doseq [{:keys [call]} (:matches query) :when call]
          (let [{:keys [proc args var]} call
                spec (get procedures proc)]
            (if (nil? spec)
              (bad! (problem :no-procedure {"{proc}" proc "{procs}" (str/join ", " (map #(str % "(…)") (sort (keys procedures))))}))
              (let [specs (:args spec)
                    need (count (remove #(nth % 2 nil) specs))]
                (when (or (< (count args) need) (> (count args) (count specs)))
                  (bad! (problem :call-arity {"{proc}" proc "{takes}" (str/join ", " (map (fn [[_ w opt]] (str (when opt "optional: ") w)) specs))
                                              "{need}" need "{most}" (count specs)})))
                (doseq [[i [k w] a] (map vector (range) specs args) :when (and (some? a) (not= k (kind-of a)))]
                  (bad! (problem (keyword (str "call-arg-" (name k))) {"{proc}" proc "{what}" w "{n}" (inc i) "{value}" (pr-str a)})))
                (when-let [i (rel-arg proc)]
                  (let [r (get args i)]
                    (when (and (string? r) (seq r) (nil? (resolve-rel voc r)))
                      (bad! (problem :no-relation {"{rel}" r "{has}" (str/join ", " (sort (keys (:relations voc))))})
                            (maybe r (concat (keys (:relations voc)) (keep :label (vals (:relations voc)))))))))))
            (when (contains? @(:nodes acc) var) (bad! (problem :yield-used {"{var}" var})))
            (vswap! calls conj {:proc proc :var var
                                ;; a relation argument as the ontology names it (by id or title)
                                :args (let [i (rel-arg proc) r (when i (get args i))]
                                        (if (and (string? r) (seq r)) (assoc (vec args) i (or (resolve-rel voc r) r)) (vec args)))})
            (vswap! (:nodes acc) assoc var {:types nil :props nil :call (dec (count @calls))})
            (vswap! (:seen acc) conj var)))
        (read-patterns! voc bad! acc (mapcat :patterns (:matches query)) #{})
        (let [nodes @(:nodes acc) rels @(:rels acc) paths @(:paths acc)
              sc (scope voc nodes rels)
              where (let [ws (keep :where (:matches query))] (cond (empty? ws) nil (= 1 (count ws)) (first ws) :else (into [:and] ws)))
              ;; a query of ONE node reads a bare name as that node's field — a filter's way
              ;; (`team = 'alpha'`); with more than one the name must say whose (`v.team`)
              where (when where (check-expr voc bad! sc (bind-fields where (when (and (= 1 (count nodes)) (empty? rels)) (key (first nodes)))
                                                                     bad! (type-field? voc))))
              defined (into (set (keys nodes)) (concat (keys (:rel-vars sc)) (keys paths)))
              ret (:return query)
              ;; v.type in RETURN or ORDER BY is labels(v)
              type->labels (fn [e] (if (and (not (type-field? voc)) (= :prop (first e)) (= "type" (nth e 2))) [:labels (second e)] e))
              items (if (:star ret)
                      (mapv (fn [v] {:expr [:var v]}) (remove #(str/starts-with? % "_") (concat (keys nodes) (keys (:rel-vars sc)) (keys paths))))
                      (mapv #(update % :expr type->labels) (:items ret)))
              query (update query :order (fn [o] (mapv (fn [[e d]] [(type->labels e) d]) o)))
              table? (some (fn [{:keys [expr as]}] (or as (not= :var (first expr)))) items)
              aliases (into {} (keep (fn [{:keys [expr as]}] (when as [as expr]))) items)
              item-check (fn [[k a b c :as e]]
                           (case k
                             :var (cond (not (or (contains? defined a) (contains? aliases a))) (bad! (problem :not-in-match {"{var}" a}))
                                        ;; a table's cell is a node or a value: a link or a path has no single one
                                        (and table? (not (contains? nodes a)) (not (contains? aliases a)))
                                        (bad! (problem :link-in-table {"{var}" a})))
                             :prop (apply bad! (prop-problems sc e nil "="))
                             :labels (when-not (contains? nodes a) (bad! (problem :labels-node {"{var}" a})))
                             :agg (do (when c (case (first c)
                                                :var (cond (not (contains? defined (second c))) (bad! (problem :not-in-match {"{var}" (second c)}))
                                                           (not (contains? nodes (second c))) (bad! (problem :count-link {"{var}" (second c)})))
                                                :prop (apply bad! (prop-problems sc c nil "="))))
                                      (when (and (#{"sum" "avg"} a) (not= :prop (first c))) (bad! (problem :agg-field {"{agg}" a})))
                                      (when (and (#{"sum" "avg"} a) (= :prop (first c)) (contains? nodes (second c)))
                                        (let [ks (set (keep #(get {"integer" :number "number" :number} %) (mapcat :bases (keep #(get-in % [:fields (nth c 2)]) ((:holders sc) (second c))))))]
                                          (when (and (seq (mapcat :bases (keep #(get-in % [:fields (nth c 2)]) ((:holders sc) (second c))))) (empty? ks))
                                            (bad! (problem :agg-number {"{agg}" a "{field}" (nth c 2)}))))))
                             nil))]
          (doseq [{:keys [expr]} items] (item-check expr))
          (doseq [[e] (:order query)]
            (cond (and (= :var (first e)) (contains? aliases (second e))) nil
                  (and (= :var (first e)) (contains? defined (second e)) (not (contains? nodes (second e))))
                  (bad! (problem :order-link {"{var}" (second e)}))
                  :else (item-check e)))
          ;; several CALLs: each after the first joined to the rest by a pattern (no cross product)
          (let [in-patterns (set (for [{:keys [patterns]} (:matches query) {:keys [elements]} patterns el (take-nth 2 elements)] (:var el)))]
            (doseq [{:keys [var]} (rest @calls) :when (not (in-patterns var))]
              (bad! (problem :second-call {"{var}" var}))))
          ;; a name with a double quote cannot be a field (it would break where the field is read)
          (doseq [n (concat (for [[_ {:keys [props]}] nodes k (keys props)] k) (for [r rels k (keys (:props r))] k)
                            (keep (fn [x] (when (and (vector? x) (= :prop (first x))) (nth x 2))) (tree-seq coll? seq (concat [where] (map :expr items)))))
                  :when (str/includes? n "\"")]
            (bad! (problem :field-quote {"{field}" n})))
          (inline-problems voc bad! sc)
          (when (empty? items) (bad! (problem :return-nothing {})))
          (when (and (:limit query) (> (:limit query) max-limit)) (bad! (problem :limit-max {"{max}" max-limit})))
          (when (and (not table?) (some (fn [[e]] (= :agg (first e))) (:order query))) (bad! (problem :order-count {})))
            {:plan {:nodes nodes :rels rels :paths paths :where where :calls @calls
                    :return (if table?
                              {:distinct (:distinct ret)
                               :columns (mapv (fn [{:keys [expr as]}] {:expr expr :name (or as (if (= :agg (first expr)) (agg-name expr) (item-name expr)))}) items)
                               :group (when (some (fn [{:keys [expr]}] (= :agg (first expr))) items)
                                        (vec (remove #(= :agg (first %)) (map :expr items))))}
                              {:vars (vec (distinct (map (comp second :expr) items))) :distinct (:distinct ret)})
                    ;; an ORDER BY an alias reads that column
                    :order (mapv (fn [[e d]] [(if (and (= :var (first e)) (contains? aliases (second e))) [:col (second e)] e) d]) (:order query))
                    :skip (:skip query) :limit (:limit query)}})))

(defn check
  "Query `text` read and verified against vocabulary `voc` → {:plan} or
   {:problems [{:msg :pos?}]} — every problem (`judged`), not only the first.

   The PLAN (what a backend reads): {:nodes {var {:types #{type-id}|nil
   :props {f v} :call i?}} :rels [{:var :from :to :dir :out|:both :types
   [rel-id]|nil :min :max :props}] :paths {var [[:node v] | [:rel i] …]}
   :calls [{:proc :args :var}] :where expr :return {:vars [var …] :distinct
   bool} — NODES to show — or {:columns [{:expr :name}] :distinct :group
   [expr …]} — a TABLE, when RETURN names properties, labels(…) or counts —
   :order [[expr :asc|:desc]] :skip :limit}. An :in link is turned round into
   :out; expr as `expr-of` makes it, types resolved to ids in [:label v
   #{ids}], EXISTS { … } a sub-plan [:exists {:nodes :rels :outer :where}]."
  [text voc]
  (let [{:keys [query problems]} (parse text)]
    (if problems {:problems problems} (judged #(check-query query voc %)))))

(def ^:private max-question "The text of a competency question's query, at most (`schema/cq-payload`)." 4000)

(defn check-now
  "`check` of a competency question's query, waiting for nobody's dear text: the guard asks
   under a graph's lock and the database's, and a write that waited there for its turn would
   hold up every graph (2026-12-26). One too long to be stored is not read at all."
  [text voc]
  (if (> (count (str text)) max-question)
    {:problems [(problem :too-long {"{max}" max-question})]}
    (binding [*turns?* false] (check text voc))))

;; --- a VIEW: queries joined by UNION / EXCEPT / INTERSECT (ISO GQL's composite query) ----

(def set-ops
  "How a view's part joins what the parts before it showed: UNION adds its
   nodes after them, EXCEPT takes its nodes away, INTERSECT keeps only theirs
   that are among its. Read left to right."
  #{"union" "except" "intersect"})

(defn parse-view
  "View `text` — one query, or several joined by UNION / EXCEPT / INTERSECT —
   → {:parts [{:op nil|\"union\"|\"except\"|\"intersect\" :query :text}]}
   (each part's own text, as written) or {:problems}."
  [text]
  (let [{:keys [tree problems]} (read-text text :view :empty-query)]
    (cond
      problems {:problems problems}
      (< max-parts (count (remove #(= :setop (first %)) (rest tree)))) {:problems [(problem :too-many-parts {"{max}" max-parts})]}
      :else
      (let [s (str text)]
        {:parts (loop [[x & more] (rest tree) op nil out []]
                  (cond (nil? x) out
                        (= :setop (first x)) (recur more (str/lower-case (second x)) out)
                        :else (let [[a b] (insta/span x)]
                                (recur more nil (conj out {:op op :query (tree->query x) :text (str/trim (subs s a b))})))))}))))

(declare step-of)

(defn check-view
  "View `text` verified against vocabulary `voc`, part by part → {:parts [{:op
   :text :plan :step}]} (:step: the step the part reads as, `step-of`) or {:problems} — every part's. A TABLE (counts, fields)
   answers alone: it joins no other part."
  [text voc]
  (let [{:keys [parts problems]} (parse-view text)]
    (if problems
      {:problems problems}
      (let [checked (judged (fn [bad!] (mapv #(assoc % :checked (check-query (:query %) voc bad!)) parts)))
            table? (some #(get-in % [:checked :plan :return :columns]) checked)]
        (cond (map? checked) checked
              (and table? (> (count parts) 1)) {:problems [(problem :table-alone {})]}
              :else {:parts (mapv (fn [{:keys [op text checked] :as part}] {:op op :text text :plan (:plan checked) :step (step-of part)}) checked)})))))

(defn check-filter
  "A FILTER's text (`parse-filter`) verified against vocabulary `voc` → {:plan}
   — the query «MATCH (n) WHERE … RETURN n ORDER BY n.title, n.id», the same
   plan every query has — or {:problems [{:msg :pos?}]}, every problem."
  [text voc]
  (let [{:keys [where problems]} (parse-filter text)]
    (if problems
      ;; a filter is a condition: where reading stops, say what one looks like, not the parser's tokens
      {:problems (mapv #(if (#{:cannot-read :cannot-read-expected :cannot-read-expected-name :cannot-read-name} (:key %))
                          (assoc (problem :filter-cannot-read (select-keys (:args %) ["{at}"])) :pos (:pos %))
                          %)
                       problems)}
      (let [nodes {"n" {:types nil :props nil}}
            {:keys [problems w]} (judged (fn [bad!] {:w (check-expr voc bad! (scope voc nodes []) (bind-fields where "n" bad! (type-field? voc)))}))]
        (if problems
          {:problems (mapv #(if (#{:no-field :no-field-has :no-field-bare :no-field-has-bare} (:key %))
                              (problem (keyword (str "filter-" (name (:key %)))) (:args %))
                              %)
                           problems)}
          {:plan {:nodes nodes :rels [] :paths {} :calls [] :where w :return {:vars ["n"] :distinct false}
                  :order [[[:prop "n" "title"] :asc] [[:prop "n" "id"] :asc]]}})))))

;; --- colouring -------------------------------------------------------------------------

(def ^:private keywords
  #{"match" "where" "return" "and" "or" "not" "in" "is" "null" "true" "false" "order" "by" "skip" "limit"
    "distinct" "asc" "desc" "ascending" "descending" "starts" "ends" "with" "contains" "call" "yield"
    "exists" "as" "count" "sum" "avg" "min" "max" "labels" "union" "except" "intersect"})

(def ^:private time-fns "Words that are the language's only before «(»: a field may be called so." #{"now" "date" "datetime" "duration"})

(def ^:private span-re
  #"(\s+)|(\"(?:[^\"\\]|\\.)*\"?)|('(?:[^'\\]|\\.)*'?)|(`(?:[^`]|``)*`?)|(<-|->|<>|!=|<=|>=|\.\.|[=<>.:|*,(){}\[\]+-])|(-?[0-9]+(?:\.[0-9]+)?)|([A-Za-zЀ-ӿ_][A-Za-z0-9Ѐ-ӿ_]*(?:-[A-Za-z0-9Ѐ-ӿ_]+)*(?:/[A-Za-zЀ-ӿ_][A-Za-z0-9Ѐ-ӿ_]*(?:-[A-Za-z0-9Ѐ-ӿ_]+)*)?)|([\s\S])")

(defn spans
  "Query `text` — or, with `opts` {:filter? true}, a FILTER's — cut into
   pieces for colouring, never failing on half-typed text: [[kind piece] …]
   that join back into `text`. Kinds: :space :kw :op :punct :str :num :var
   :label (a type: after «:» in a node, or what `type` is compared with)
   :rel (a relation after «:» in a link) :field (after «.», a key in {…}, or
   a filter's bare name) :builtin (title, id, reviewed, type) :unknown (a
   label, relation or field the ontology lacks, when `voc` is given) :proc (a
   procedure after CALL) :bad."
  [text voc & [{:keys [filter?]}]]
  (let [known? (fn [kind n] (or (nil? voc)
                                (case kind
                                  :label (some? (resolve-label voc n))
                                  :rel (some? (resolve-rel voc n))
                                  :field (or (builtins n) (some (fn [[_ t]] (or (:open? t) (contains? (:fields t) n))) (:types voc))
                                             (some (fn [[_ r]] (contains? (:fields r) n)) (:relations voc))))))
        field-kind (fn [n] (cond (builtins n) :builtin (known? :field n) :field :else :unknown))]
    ;; braces: a {field: value} map, or the block of EXISTS { … } (a pattern inside, not a map)
    (loop [[m & more] (re-seq span-re (str text)) prev nil depth {:paren 0 :brack 0 :braces []} in-list? false last-field nil out []]
      (if-not m
        out
        (let [[piece sp dq sq bq op num word] m
              nm (or word (when bq (str/replace (subs bq 1 (max 1 (dec (count bq)))) "``" "`")))
              p (second prev)
              in-brack? (pos? (:brack depth)) in-brace? (= :map (peek (:braces depth)))
              ;; a value's place: after a comparison, or inside IN's list
              value? (or (and (= :op (first prev)) (#{"=" "<>" "!=" "<" "<=" ">" ">="} p)) in-list?)
              kind (cond sp :space (or dq sq) :str num :num
                         (and word (= "call" p)) (if (or (nil? voc) (contains? procedures (str/lower-case word))) :proc :unknown)
                         op (if (#{"(" ")" "[" "]" "{" "}" "," "."} op) :punct :op)
                         nm (cond (and word (keywords (str/lower-case word)) (not (#{":" "." "|"} p))) :kw
                                  (and word (time-fns (str/lower-case word)) (not (#{":" "." "|"} p))
                                       (= "(" (some #(when-not (nth % 1) (first %)) more))) :kw
                                  (#{":" "|"} p) (let [k (if (and in-brack? (not in-list?)) :rel (if (and in-brace? (not= "|" p)) :var :label))]
                                                   (if (or (= :var k) (known? k nm)) k :unknown))
                                  (= "." p) (field-kind nm)
                                  (and in-brace? (#{"{" ","} p)) (field-kind nm)
                                  ;; what `type` is compared with is a type's name
                                  (and value? (= "type" last-field)) (if (known? :label nm) :label :unknown)
                                  filter? (field-kind nm)
                                  ;; a bare name where a value goes, in a query: no field of anything
                                  value? :unknown
                                  :else :var)
                         :else :bad)
              in-list? (cond (and (#{"(" "["} op) (= "in" p)) true (#{")" "]"} op) false :else in-list?)
              ;; the field a comparison is about: kept through IN / NOT, forgotten at AND / OR
              last-field (cond (#{:field :builtin} kind) nm
                               (and (= :kw kind) (#{"and" "or" "where" "return"} (str/lower-case nm))) nil
                               :else last-field)
              depth (case op "(" (update depth :paren inc) ")" (update depth :paren dec)
                             "[" (update depth :brack inc) "]" (update depth :brack dec)
                             "{" (update depth :braces conj (if (= "exists" p) :block :map))
                             "}" (update depth :braces #(if (seq %) (pop %) %))
                             depth)]
          (recur more (if (= :space kind) prev [kind (or op (some-> word str/lower-case) piece)]) depth in-list? last-field (conj out [kind piece])))))))

;; --- the star system as a query -----------------------------------------------------------

(defn- quote-str [x] (str "'" (str/replace (str x) #"[\\']" (fn [c] (str "\\" c))) "'"))
(defn- quote-name [x] (let [x (str x)] (if (re-matches #"[A-Za-z_][A-Za-z0-9_]*" x) x (str "`" (str/replace x "`" "``") "`"))))

(defn star-text
  "A node and its neighbours — the star system around it — as a query:
   `relation` only (any but grounded-in when nil), `direction` \"out\" | \"in\"
   | \"both\" (default), up to `depth` links away (1–3), at most `limit` rows."
  [id {:keys [relation direction depth limit]}]
  (let [d (or depth 1)
        body (str (when relation (str ":" (quote-name relation))) (when (> d 1) (str "*1.." d)))
        link (case direction "out" (str "-[" body "]->") "in" (str "<-[" body "]-") (str "-[" body "]-"))]
    (str "MATCH (c {id: " (quote-str id) "})" link "(n) RETURN DISTINCT c, n ORDER BY n.id" (when limit (str " LIMIT " (long limit))))))

(defn- star-in
  "`star-of` a query as read (`parse`'s :query)."
  [query]
  (let [[m & more] (:matches query)
        [p & ps] (:patterns m)
        [a r b :as els] (:elements p)]
    (when (and query (nil? more) (:patterns m) (nil? ps) (= 3 (count els)) (nil? (:where m)) (nil? (:call m)))
      (let [[centre far dir] (cond (get-in a [:props "id"]) [a b (:dir r)]
                                   (get-in b [:props "id"]) [b a (case (:dir r) :out :in :in :out :both)])]
        (when (and centre (= 1 (count (:props centre))) (empty? (:labels centre)) (empty? (:props far)))
          {:id (get-in centre [:props "id"]) :relation (first (:types r)) :direction (case dir :out "out" :in "in" "both")
           ;; *1.. reaches as far as a range may
           :depth (or (:max r) (if (:var-length? r) max-hops 1))})))))

(defn star-of
  "When query `text` is a star system — one pattern from a node given by its
   id across one link to others — {:id :relation :direction :depth}; else nil.
   The map lays such a scene out around that node."
  [text]
  (star-in (:query (parse text))))

;; --- every view is a query (wiki/Views.md § Every view is a query) -----------------------
;; A view's steps — show, expand, path, select, find, galaxy, cycles, hide, filter,
;; unreviewed, conversations — are each a PART of one query text, joined by UNION /
;; EXCEPT / INTERSECT (`set-ops`). `step-text` writes a step as its part, `view-text` a
;; recipe as its view; `steps-of` reads a view back as steps — what the map's words
;; and layouts read — every part it does not recognise a `query` step of its own text.

(def ^:private by-title " RETURN n ORDER BY n.title, n.id")
(defn- lit [v] (cond (string? v) (quote-str v) (boolean? v) (if v "true" "false") (nil? v) "null" :else (str v)))
(defn- page [limit from] (str (when (and from (pos? from)) (str " SKIP " (long from))) (when limit (str " LIMIT " (long limit)))))
(defn- ids-in [ids] (str "n.id IN [" (str/join ", " (map quote-str ids)) "]"))
(defn- field-of [f] (str "n." (quote-name f)))

(defn step-text
  "Step `st` (as `scenes/step-schema` reads it) as a query — the part of a view
   it is. `first?`: it begins the view (a filter, an unreviewed or a
   conversations step then pages the graph's, by title, as its step did)."
  [{:keys [step] :as st} first?]
  (case step
    "all" (str "MATCH (n)" by-title)
    "show" (str "MATCH (n) WHERE " (ids-in (:ids st)) " RETURN n")
    ;; at most 50 neighbours unless asked — the map's own «add neighbours» (`scene/expand!`)
    "expand" (star-text (:id st) (update st :limit #(or % 50)))
    "path" (let [{:keys [from to max-length relation directed max-paths]} st
                 more (cond max-paths [(or max-length 6) (or relation "") (boolean directed) max-paths]
                            directed [(or max-length 6) (or relation "") true]
                            (seq relation) [(or max-length 6) relation]
                            max-length [max-length])]
             (str "CALL path(" (str/join ", " (map lit (concat [from to] more))) ") YIELD n RETURN n"))
    "select" (let [{:keys [type where limit from]} st
                   conds (for [[f v] (sort-by key where)]
                           (cond (vector? v) (str (field-of f) " IN [" (str/join ", " (map lit v)) "]")
                                 (map? v) (str/join " AND " (concat (when (some? (:min v)) [(str (field-of f) " >= " (lit (:min v)))])
                                                                    (when (some? (:max v)) [(str (field-of f) " <= " (lit (:max v)))])))
                                 :else (str (field-of f) " = " (lit v))))]
               (str "MATCH (n:" (quote-name type) ")" (when (seq conds) (str " WHERE " (str/join " AND " conds))) by-title (page (or limit 200) from)))
    "find" (let [{:keys [query limit mode]} st]
             (str "CALL find(" (str/join ", " (map lit (concat [query] (cond mode [(or limit 20) mode] limit [limit])))) ") YIELD n RETURN n"))
    "galaxy" (str "CALL galaxy(" (quote-str (:hub st)) (when (false? (:border st)) ", false") ") YIELD n RETURN n")
    "cycles" (str "CALL cycles(" (when (seq (:relation st)) (quote-str (:relation st))) ") YIELD n RETURN n" (page (:limit st) nil))
    "window" (str "CALL window(" (quote-str (:id st)) ") YIELD n RETURN n")
    "hide" (let [{:keys [ids type]} st]
             (str "MATCH (n" (when (and type (empty? ids)) (str ":" (quote-name type))) ")"
                  (cond (and (seq ids) type) (str " WHERE " (ids-in ids) " OR n:" (quote-name type))
                        (seq ids) (str " WHERE " (ids-in ids))
                        type nil
                        :else " WHERE n.id IN []")
                  " RETURN n"))
    "query" (str/trim (:text st))
    "filter" (str "MATCH (n) WHERE " (str/replace (str/trim (:where st)) #"^(?i:where)\s+" "") (if first? (str by-title (page (or (:limit st) 2000) (:from st))) " RETURN n"))
    "unreviewed" (str "MATCH (n" (when (:type st) (str ":" (quote-name (:type st)))) ") WHERE NOT n.reviewed"
                      (if first? (str by-title (page (or (:limit st) 200) (:from st))) " RETURN n"))
    ("conversations" "questions") (str "CALL conversations() YIELD n RETURN n" (when first? (page (or (:limit st) 200) (:from st))))))

(defn step-op
  "How step `st` joins the view so far: nil — it begins the view anew (`all`,
   `show` alone, or the first step) — else one of `set-ops`."
  [{:keys [step]} first?]
  (cond (or first? (#{"all" "show" "window"} step)) nil
        (= "hide" step) "except"
        (#{"filter" "unreviewed" "conversations" "questions"} step) "intersect"
        :else "union"))

(defn join-parts
  "Parts [{:op :text}] as one view's text."
  [parts]
  (str/join "\n" (map (fn [{:keys [op text]}] (str (when op (str (str/upper-case op) " ")) text)) parts)))

(defn view-text
  "Recipe `rc` (steps) as ONE view: each step its part, joined by how it
   joins (its :op when it has one, else `step-op`); a step that begins anew
   drops what came before it."
  [rc]
  (join-parts
   (reduce (fn [parts st]
             ;; a step read back from a view keeps how it joined (`steps-of`: a show ADDED is a union)
             (let [first? (empty? parts) op (cond first? nil (contains? st :op) (:op st) :else (step-op st first?))]
               (if (nil? op) [{:op nil :text (step-text st true)}] (conj parts {:op op :text (step-text st false)}))))
           [] rc)))

(defn- where-text
  "A part's WHERE as written, when the part is «MATCH (n) WHERE … RETURN n …»."
  [text]
  (second (re-find #"(?s)^MATCH \(n\) WHERE (.*?) RETURN n(?: ORDER BY n\.title, n\.id)?(?: SKIP \d+)?(?: LIMIT \d+)?$" text)))

(defn- conj-of [w] (if (= :and (first w)) (rest w) (when w [w])))

(defn- select-where
  "A select's conditions read back: {field value | [values] | {:min :max}}, or nil when they are no select's."
  [w]
  (reduce (fn [m c]
            (let [[t x y z] c
                  field (fn [p] (when (and (vector? p) (= :prop (first p)) (= "n" (second p))) (nth p 2)))]
              (cond (nil? m) nil
                    (and (= :cmp t) (field y) (= :val (first z)))
                    (case x "=" (assoc m (field y) (second z)) ">=" (assoc-in m [(field y) :min] (second z)) "<=" (assoc-in m [(field y) :max] (second z)) nil)
                    (and (= :in t) (field x) (every? (complement vector?) y)) (assoc m (field x) (vec y))
                    :else nil)))
          {} (conj-of w)))

(defn- step-of
  "A view's part {:op :query :text} → the step it was written from, with :op —
   or {:step \"query\" :text} for any other query."
  [{:keys [op query text]}]
  (let [{:keys [matches order skip limit]} query
        [m & more] matches
        els (when (and m (nil? more) (= 1 (count (:patterns m)))) (:elements (first (:patterns m))))
        node (when (and (= 1 (count els)) (= "n" (:var (first els))) (empty? (:props (first els)))) (first els))
        [ty & tys] (:labels node)
        w (:where m)
        titled? (= [[[:prop "n" "title"] :asc] [[:prop "n" "id"] :asc]] order)
        ids (when (and (= :in (first w)) (= [:prop "n" "id"] (second w))) (vec (nth w 2)))
        unrev? (= w [:not [:cmp "=" [:prop "n" "reviewed"] [:val true]]])
        {:keys [proc args]} (:call m)
        [a b c d e] args
        st (cond
             (and (:call m) (nil? more)) (case proc
                                           "find" (cond-> {:step "find" :query a} b (assoc :limit b) c (assoc :mode c))
                                           "galaxy" {:step "galaxy" :hub a :border (not (false? b))}
                                           "cycles" (cond-> {:step "cycles"} (seq a) (assoc :relation a) limit (assoc :limit limit))
                                           "path" (cond-> {:step "path" :from a :to b} c (assoc :max-length c) (seq d) (assoc :relation d) e (assoc :directed true)
                                                    (get args 5) (assoc :max-paths (get args 5)))
                                           "window" {:step "window" :id a}
                                           "conversations" {:step "conversations"}
                                           nil)
             (star-in query) (let [{:keys [id relation direction depth]} (star-in query)]
                              (cond-> {:step "expand" :id id :direction direction :depth depth} relation (assoc :relation relation) limit (assoc :limit limit)))
             (nil? node) nil
             (and (nil? w) (nil? ty) titled?) {:step "all"}
             (and (= "except" op) (nil? w) ty (nil? tys)) {:step "hide" :type ty}
             (and (= "except" op) (nil? ty) ids) {:step "hide" :ids ids}
             (and (= "except" op) (nil? ty) (= :or (first w)) (= 3 (count w)) (= [:prop "n" "id"] (second (second w))) (= :label (first (nth w 2))))
             {:step "hide" :ids (vec (nth (second w) 2)) :type (first (nth (nth w 2) 2))}
             (and ids (nil? ty)) {:step "show" :ids ids}
             (and unrev? (nil? tys)) (cond-> {:step "unreviewed"} ty (assoc :type ty))
             (and ty (nil? tys) titled? (or (nil? w) (select-where w))) (cond-> {:step "select" :type ty} (seq (select-where w)) (assoc :where (select-where w)))
             (and (nil? ty) w (where-text text)) {:step "filter" :where (where-text text)}
             :else nil)]
    (assoc (or (when st (cond-> st
                          (and skip (#{"select" "filter" "unreviewed" "conversations"} (:step st))) (assoc :from skip)
                          (and limit (#{"select" "filter" "unreviewed" "conversations"} (:step st))) (assoc :limit limit)))
               {:step "query" :text text})
           :op op)))

(defn steps-of
  "View `text` read back as steps [{:step … :op}] (`step-of`), or nil when it does not read."
  [text]
  (when-let [parts (:parts (parse-view text))] (mapv step-of parts)))

(defn relations-used
  "The relation ids a checked PLAN reads — its links, those inside EXISTS,
   a CALL cycles' relation — as the ontology names them (strings): the
   competency questions' «which relations are needed». A link of any
   relation names none."
  [plan]
  (let [in-expr (fn walk [x] (cond (and (vector? x) (= :exists (first x))) (concat (mapcat :types (:rels (second x))) (walk (:where (second x))))
                                   (vector? x) (mapcat walk x)
                                   :else nil))]
    (vec (distinct (concat (mapcat :types (:rels plan))
                           (in-expr (:where plan))
                           (keep (fn [{:keys [proc args]}] (when-let [i (rel-arg proc)] (not-empty (get args i)))) (:calls plan)))))))

(defn examples
  "Example texts in the words of profile `p` — what an empty editor shows:
   {:query :gap :filter}, or nil when it has no type. `:gap` is a competency
   question asked as a query: the nodes WITHOUT an answer."
  [p]
  (when-let [t0 (first (:node-types p))]
    (let [r (or (first (filter #(and (seq (:from %)) (seq (:to %)) (not (:reserved? %))) (profile/relations p)))
                (first (remove #(or (:reserved? %) (= :grounded-in (:id %))) (profile/relations p))))
          types (set (map :id (:node-types p)))
          t (profile/qname (or (first (filter types (sort (:from r)))) (:id t0)))
          f (first (filter #(seq (:enum %)) (:fields (typing/describe p (keyword t)))))]
      {:query (if r (str "MATCH (a:" t ")-[:" (profile/qname (:id r)) "]->(b) RETURN a, b") (str "MATCH (a:" t ") RETURN a"))
       :gap (if r (str "MATCH (a:" t ") WHERE NOT EXISTS { (a)-[:" (profile/qname (:id r)) "]->() } RETURN a") (str "MATCH (a:" t ") RETURN a"))
       :filter (str "type = " t (when f (str " AND " (:name f) " = \"" (first (:enum f)) "\"")))})))

(def reference
  "The language in short, for a model that writes it (the assistant's
   `query-help`): read ON DEMAND, never part of every prompt."
  (str/join "\n"
   ["THE GRAPH QUERY LANGUAGE — a read-only subset of Cypher / ISO GQL, checked against the ontology before it runs."
    "A VIEW is one query:  MATCH (s:Service)-[:calls*1..3]->(t) WHERE s.team = \"alpha\" AND NOT t.reviewed RETURN s, t"
    "- Nodes (v:Type|Other {field: value}); a type or an interface, by id or title, any case. Links -[r:rel|other]-> (a relation by id or title; a hyphen in a name needs no quoting: -[:owned-by]->)  <-[…]-  -[…]-; a range *1..3 (at most 6; * alone is 1..3)."
    "- Several MATCH, or patterns separated by commas, each sharing a node with what came before."
    "- WHERE: = <> < <= > >=, IN ['a', 'b'], 'x' IN v.listField, IS [NOT] NULL, LIKE '%part%' (any case), STARTS WITH / ENDS WITH / CONTAINS (exact), v:Type, EXISTS { (v)-[:rel]->(:Type) }, NOT, AND, OR, brackets; a yes/no field alone is true."
    "- A missing field is unknown: it matches neither = nor <>; ask IS NULL."
    "- TIME: a date-time field compared with now(), date('2026-12-01') or datetime('2026-12-01T10:00:00Z'), ± duration('P2D') (ISO: PnW, PnD, PTnH, PTnM, PTnS, P1DT12H; no months or years): r.started < now() - duration('P2D'). now() is one instant per run."
    "- Built-in node fields: title, id, reviewed, type (v.type = Service is a type test unless the ontology declares a field «type»). A link has its own fields, no title or id."
    "- RETURN [DISTINCT] variables, a path p = (…)…, or *; ORDER BY, SKIP, LIMIT."
    "- COUNTS make a TABLE: RETURN s.team AS team, count(*) AS n ORDER BY n DESC — count(*), count(DISTINCT x), sum / avg / min / max of a field, labels(v); grouped by the rest of RETURN."
    "- The graph's algorithms: CALL find('words') YIELD n (words and meaning), CALL galaxy('node id'[, false]) YIELD n, CALL cycles(['relation']) YIELD n; a WHERE or MATCH may follow from n."
    "- Language words (MATCH, WHERE, AND, IN, ORDER…) are no bare names: write `order` in backticks."
    "A FILTER is a condition on ONE node n, its fields bare, values quoted:  type = Service and team = \"alpha\" and replicas >= 3"
    "- type in (Service, Store); team not in ('a', 'b'); title like \"%pay%\"; 'x' IN tags; EXISTS { (n)-[:reads]->() }; n:Type."
    "Every problem comes back named: fix it and propose again."]))

