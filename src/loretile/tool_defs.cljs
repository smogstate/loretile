(ns loretile.tool-defs
  "The assistant's browser tools (:auto — reads, look-don't-touch; :action —
   one-tap cards). Each is one map; the prompt and the dispatcher derive from
   loretile.tools. The graph's own reads (describe-ontology, check-model,
   check-cqs, list-nodes, list-edges, search-nodes, open-node) are the
   server's MCP tools (loretile.tools/offered); search-nodes and open-node
   stay here for a tutor's fence and for a server that does not answer.
   Results are written for the MODEL: plain lines, English field labels, the
   graph's own content in its own language. Loaded at boot by core."
  (:require [clojure.string :as str]
            [loretile.chat :as chat]
            [loretile.changesets :as cs]
            [loretile.exercise :as ex]
            [loretile.filters :as filters]
            [loretile.home :as home]
            [loretile.query :as query]
            [loretile.fold :as fold]
            [loretile.sync :as sync]
            [loretile.graph-tools :as gt]
            [promesa.core :as p]
            [loretile.profile :as profile]
            [loretile.guide :as guide]
            [loretile.i18n :refer [t]]
            [loretile.store :as store]
            [loretile.learn :as learn]
            [loretile.scene :as scene]
            [loretile.tools :as tools]
            [loretile.ui :as ui]))

(defn- title [kg id] (get-in kg [:concepts id :title] id))

(tools/register!
 {:name "search-nodes" :confirm :auto
  :args {:query "words" :mode "hybrid|semantic|verbatim"}
  ;; i18n-ignore — a tool description for the model
  :doc "найти узлы графа (темы — в учебном графе) в названии, определении и материалах; mode: hybrid (по умолчанию — слова и смысл вместе), semantic (по смыслу, даже другими словами), verbatim (точно эта фраза, как написано); вернёт id, название, начало определения"
  ;; runs here only inside a tutor's `fence` (the course: only topics inside it
  ;; are found, only the material a learner of it reads is searched) or when
  ;; the server does not answer — else the server's search-nodes (loretile.tools)
  :handler (fn [{:keys [kg fence locale]} {:keys [query mode]}]
             (gt/search-nodes kg fence query (when fence (fn [id] (learn/objects-of kg id locale (fence id))))
                              (#{"hybrid" "semantic" "verbatim"} (some-> mode str))))})

(tools/register!
 {:name "open-node" :confirm :auto
  :args {:id "node-id"}
  ;; i18n-ignore
  :doc "открыть узел (тему) по id: определение, все связи в обе стороны, материалы, вопросы, открытые вопросы к эксперту"
  ;; questions are COUNTED, never shown: no stem, no option, no key reaches the model.
  ;; With a `fence` (the tutor: {topic level} of its course) the material is
  ;; what a learner of that course reads, and no title outside it is named
  :handler (fn [{:keys [kg fence locale]} {:keys [id]}]
             (gt/open-node {:kg kg :fence fence
                            :objects-of (when fence #(learn/objects-of kg % locale (fence %)))}
                           id))})

(tools/register!
 {:name "list-courses" :confirm :auto
  :args {}
  ;; i18n-ignore
  :doc "курсы этого графа: id, название, язык, цели с уровнями"
  :handler
  (fn [{:keys [kg]} _]
    (if (empty? (:courses kg))
      "no courses in this graph"
      (str/join "\n" (for [[id c] (sort-by key (:courses kg))]
                       (str id " — " (:title c) " [" (or (:locale c) "any") "]: "
                            (str/join ", " (for [[t l] (:targets c)] (str (title kg t) " @" (name l)))))))))})

(tools/register!
 {:name "learner-gaps" :confirm :auto
  :args {:course "course-id"}
  ;; i18n-ignore
  :doc "где ученик этого устройства стоит по курсу: что знает, где пробелы, что не проверить (по журналу попыток)"
  :handler
  (fn [{:keys [kg graph-id]} {:keys [course]}]
    (if-let [c (get-in kg [:courses course])]
      (let [{:keys [known gaps untested]} (learn/course-report kg graph-id (assoc c :graph-id graph-id))
            line (fn [label ids] (str label " (" (count ids) "): " (if (seq ids) (str/join ", " (map #(title kg %) ids)) "—")))]
        (str/join "\n" [(str "course " course " — " (:title c))
                        (line "known" known) (line "gaps" gaps) (line "untested" untested)]))
      (str "no course with id " course " (use list-courses)")))})

(tools/register!
 {:name "search-catalog" :confirm :auto
  :args {:query "words"}
  ;; i18n-ignore
  :doc "найти опубликованные курсы во ВСЕХ графах этого устройства по словам (название курса и тем); вернёт id курса, граф, сколько тем ученик уже доказал"
  :handler
  (fn [_ {:keys [query]}]
    (let [q (gt/stems query)
          rows (for [{gid :id gtitle :title gkg :kg} (store/graph-kgs)
                     [cid c] (:courses gkg)
                     :let [hay (gt/fold-text (str (:title c) " " (str/join " " (map #(title gkg (first %)) (:targets c)))))
                           score (if (empty? q) 1 (count (filter #(str/includes? hay %) q)))]
                     :when (pos? score)]
                 [score gid gtitle gkg cid c])]
      (if (empty? rows)
        (str "no published course matches «" query "» on this device")
        (str/join "\n" (for [[_ gid gtitle gkg cid c] (take 6 (sort-by (comp - first) rows))
                             :let [p (learn/course-progress gkg gid (assoc c :graph-id gid))]]
                         (str cid " — " (:title c) " [graph «" gtitle "», " (or (:locale c) "any") "]: "
                              (:total p) " topics, already proven " (:closed p) ", " (name (:state p))))))))})

(defn- ontology-of
  "A registry row's ontology as the model reads it — the server's list says it
   when the row does not: none yet, the built-in types ontology, or the
   ontology graph it is bound to."
  [{:keys [id ontology]}]
  (let [l @sync/listed
        ontology (or ontology (when (sequential? l) (some #(when (= id (:id %)) (:ontology %)) l)))]
  (cond (nil? ontology) "no ontology yet"
        (= fold/types-ontology ontology) "ontology (this graph describes types and relations)"
        :else (str "bound to ontology graph " ontology " «" (store/graph-title ontology) "»"))))

;; the server graphs list-graphs last saw — open-graph's card is labelled
;; synchronously, and a server graph is known only by that listing
(defonce ^:private server-listed (atom {}))

(tools/register!
 {:name "list-graphs" :confirm :auto
  :args {}
  ;; i18n-ignore
  :doc "графы: какие есть на этом устройстве (id, название, онтология, какой открыт) и — если есть сервер — какие хранит сервер, но их ещё нет здесь"
  :handler
  (fn [_ _]
    (let [here (str "on this device:\n"
                    (str/join "\n" (for [g @store/graphs]
                                     (str (:id g) " — «" (:title g) "» [" (ontology-of g) "]"
                                          (when (= (:id g) @store/current) " (open now)")))))]
      (-> (p/let [rows (sync/server-graphs)
                    mine (set (map :id @store/graphs))
                    others (remove #(mine (:id %)) rows)]
              (reset! server-listed (into {} (map (juxt :id identity) rows)))
              (str here "\n\non the server, not on this device yet:\n"
                   (if (seq others)
                     (str/join "\n" (for [g others] (str (:id g) " — «" (or (:title g) (:id g)) "» (" (or (:events g) 0) " events)")))
                     "none")))
          (p/catch (fn [_] (str here "\n\nthe server did not answer"))))))})

(tools/register!
 {:name "list-changesets" :confirm :auto
  :args {}
  ;; i18n-ignore
  :doc "изменения (changesets), которые сервер держит для этого графа и которые ещё не применены: id, название, откуда"
  :handler (fn [{:keys [graph-id]} _]
             (-> (p/let [rows (sync/changesets (or graph-id @store/current))]
                     (reset! cs/pending (vec rows))
                     (if (seq rows)
                       (str/join "\n" (for [{:keys [id title source]} rows] (str id " — «" title "»" (when source (str " (" source ")")))))
                       "no pending changesets for this graph"))
                 (p/catch (fn [_] "the server did not answer"))))})

;; --- actions: one-tap cards, never run by the model (:action) ----------------

(defn- ontology-choice
  "The ontology a new graph may take, normalized, or nil when there is no
   such choice: the Learning model (default, `fold/learning-model-id`), the
   types ontology, or a whole ontology graph of this device."
  [o]
  (let [o (some-> o str str/trim not-empty)]
    (cond (or (nil? o) (= fold/learning-model-id o)) fold/learning-model-id
          (#{fold/types-ontology "types"} o) fold/types-ontology
          (and (store/graph-on-device? o) (store/whole-ontology? o)) o)))

(defn- opened!
  "The assistant opened graph `gid` (nil: it did not). Cards left from the
   graph before would hold the conversation (they belong to another graph,
   chat/foreign?): that sitting goes to the history, where it can be
   reopened, and a new one starts here, saying which graph is open."
  [gid]
  (when gid
    (when (seq @chat/cards) (chat/new-conversation!))
    (swap! chat/msgs conj {:who :sys :text (t :chat/graph-opened {"{title}" (store/graph-title gid)})})))

(tools/register!
 {:name "create-graph" :confirm :action
  :args {:title "the new graph's name" :ontology "urn:loretile:demo:learning-model | ontology | <ontology graph id from list-graphs>"}
  ;; i18n-ignore
  :doc "создать новый граф и открыть его: ontology — urn:loretile:demo:learning-model (онтология «Обучение», по умолчанию), ontology (граф, описывающий типы и связи) или id графа-онтологии этого устройства (данные по ней)"
  ;; the title is model text on a button: capped
  :label (fn [_ {:keys [title ontology]}]
           (let [tt (str/trim (str title)) o (ontology-choice ontology)]
             (when (and (seq tt) o)
               (t :chat/action-create-graph
                  {"{title}" (if (> (count tt) 60) (str (subs tt 0 60) "…") tt)
                   "{ontology}" (cond (= fold/learning-model-id o) (t :ui/demo-learning-model-t)
                                      (= fold/types-ontology o) (t :ui/ontology-types-builtin)
                                      :else (store/graph-title o))}))))
  :run (fn [_ {:keys [title ontology]}]
         (store/after! (store/create-graph! (str/trim (str title)) (ontology-choice ontology)) opened!))})

(tools/register!
 {:name "create-model" :confirm :action
  :args {:title "the ontology's name" :about "what it describes, in the user's words" :data "yes | no — also a data graph on it"}
  ;; i18n-ignore
  :doc "создать онтологию (типы, поля, связи) по просьбе «создай онтологию / модель для …» и открыть её; затем предложу её типы, интерфейсы, форматы значений и связи карточками и проверю онтологию. data: yes — ещё и граф данных по ней, если пользователь хочет сразу заполнять"
  :label (fn [_ {:keys [title data]}]
           (let [tt (str/trim (str title))
                 tt (if (> (count tt) 60) (str (subs tt 0 60) "…") tt)]
             (when (seq tt)
               (t (if (= "yes" (str data)) :chat/action-create-model-data :chat/action-create-model) {"{title}" tt}))))
  :run (fn [_ {:keys [title about data]}]
         (let [tt (str/trim (str title))
               mt (t :ui/model-title {"{title}" tt})]
           (if (= "yes" (str data))
             ;; the model left open, its data graph beside it (the «new graph» form's «Your own model»)
             (when-let [oid (store/create-model-and-data! tt mt nil)]
               (let [gid (some #(when (and (= oid (:ontology %)) (= tt (:title %))) (:id %)) (reverse @store/graphs))]
                 (opened! oid)
                 (chat/design-model! oid mt (str about) gid)))
             (when-let [oid (store/new-ontology-graph! tt)]
               (opened! oid)
               (chat/design-model! oid tt (str about))))))})

(tools/register!
 {:name "open-graph" :confirm :action
  :args {:id "graph-id from list-graphs"}
  ;; i18n-ignore
  :doc "открыть граф: с этого устройства или — с сервера (из list-graphs) — принести его сюда и открыть"
  :label (fn [_ {:keys [id]}]
           (let [id (str id)]
             (cond (= id @store/current) nil
                   (store/graph-on-device? id) (t :chat/action-open-graph {"{title}" (store/graph-title id)})
                   (get @server-listed id) (t :chat/action-open-graph {"{title}" (or (:title (get @server-listed id)) id)}))))
  :run (fn [_ {:keys [id]}]
         (let [id (str id)]
           (if (store/graph-on-device? id)
             (opened! (when (store/switch-graph! id) id))
             (when-let [g (get @server-listed id)] (p/then (sync/open-server-graph! g) opened!)))))})

;; the person's own sessions on the server (loretile.server.sessions): found here, loaded
;; only behind a card the person taps — never another person's (the server answers none)
(tools/register!
 {:name "search-sessions" :confirm :auto
  :args {:query "words"}
  ;; i18n-ignore
  :doc "найти СВОИ прошлые сессии ассистента на сервере (прочитанные документы и что в них найдено) по словам и по смыслу — в названии, документах, кандидатах, решениях, вопросах; лучшие первыми; вернёт id сессии, название, когда, сколько документов и кандидатов, состояние, что совпало. Чтобы продолжить одну — предложи load-session"
  :handler (fn [_ {:keys [query]}]
             (-> (chat/refresh-sessions! (str query))
                 (p/then (fn [ss]
                           (if (empty? ss)
                             (str "no session of yours matches «" query "»")
                             (str/join "\n" (for [s (take 10 ss)]
                                              (str (:session s) " — «" (:title s) "», " (chat/session-when (:at s)) ", "
                                                   (:documents s) " documents, " (:candidates s) " candidates, " (:state s)
                                                   (when-let [{:keys [why text]} (:match s)] (str " · matched by " why ": " text))))))))))})

(tools/register!
 {:name "load-session" :confirm :action
  :args {:id "session id from search-sessions"}
  ;; i18n-ignore
  :doc "загрузить свою сессию (из search-sessions) в эту беседу: её граф откроется, её кандидаты станут карточками"
  :label (fn [_ {:keys [id]}]
           (when-let [s (some #(when (= (str id) (:session %)) %) @chat/server-sessions)]
             (t :chat/action-load-session {"{title}" (:title s) "{when}" (chat/session-when (:at s))})))
  :run (fn [_ {:keys [id]}]
         (when-let [s (some #(when (= (str id) (:session %)) %) @chat/server-sessions)]
           (chat/load-session! s)))})

(tools/register!
 {:name "apply-changeset" :confirm :action
  :args {:id "changeset id from list-changesets"}
  ;; i18n-ignore
  :doc "взять изменение (changeset) в работу: его текст прочитаю против графа и предложу карточки — новые узлы, связи, правки и удаления существующих"
  :label (fn [_ {:keys [id]}]
           (when-let [{:keys [title]} (some #(when (= (str id) (:id %)) %) @cs/pending)]
             (t :chat/action-apply-changeset {"{title}" title})))
  :run (fn [_ {:keys [id]}] (cs/pick! (str id)))})

(tools/register!
 {:name "go-to-node" :confirm :action
  :args {:id "node-id"}
  ;; i18n-ignore
  :doc "открыть узел (тему) на карте автора"
  :label (fn [{:keys [kg]} {:keys [id]}]
           (when (get-in kg [:concepts id]) (t :chat/action-go-topic {"{title}" (title kg id)})))
  :run (fn [_ {:keys [id]}] (set! js/location.hash (str "#/c/" id)))})

(tools/register!
 {:name "start-course" :confirm :action
  :args {:course "course-id"}
  ;; i18n-ignore
  :doc "открыть курс в режиме ученика"
  ;; any graph on the device — the catalog spans them all
  :label (fn [_ {:keys [course]}]
           (when-let [{c :course} (store/find-course course)] (t :chat/action-start-course {"{title}" (:title c)})))
  :run (fn [_ {:keys [course]}] (set! js/location.hash (str "#/learn/" course)))})

(tools/register!
 {:name "draft-exercises" :confirm :action
  :args {:id "topic-id"}
  ;; i18n-ignore
  :doc "предложить упражнения с запуском по теме (стенд: каждое проверяется запуском)"
  :label (fn [{:keys [kg]} {:keys [id]}]
           (when (get-in kg [:concepts id]) (t :chat/action-draft {"{title}" (title kg id)})))
  :run (fn [{:keys [kg]} {:keys [id]}] (chat/draft-exercises! id (ex/graph-runtime kg)))})

(tools/register!
 {:name "build-from-material" :confirm :action
  :args {:goal "what the learner wants to learn"}
  ;; i18n-ignore
  :doc "подходящего курса нет: собрать курс из СВОЕГО материала ученика (файл) — личный граф, темы, вопросы, курс"
  ;; the goal is model text on a button: capped
  :label (fn [_ {:keys [goal]}]
           (let [g (str/trim (str goal))]
             (when (seq g) (t :guide/action-build {"{goal}" (if (> (count g) 60) (str (subs g 0 60) "…") g)}))))
  ;; the tap is the user gesture a file picker needs; everything after it
  ;; runs only once a file is chosen
  :run (fn [_ {:keys [goal]}]
         (let [goal (str/trim (str goal))
               input (js/document.createElement "input")]
           (set! (.-type input) "file")
           (set! (.-accept input) chat/accept-types)
           (set! (.-onchange input)
                 (fn [_]
                   ;; the file is read FIRST: an unreadable, empty or non-text
                   ;; file creates nothing and says so where the learner is
                   (when-let [f (aget (.-files input) 0)]
                     (let [say! #(swap! guide/msgs conj {:who :sys :text %})]
                       (-> (chat/read-file f)
                           (.then (fn [d]
                                    (cond
                                      (chat/blank-doc? d) (say! (t :guide/build-empty {"{name}" (.-name f)}))
                                      ;; never mid-intake: its cards would land in the new sitting
                                      @chat/busy (say! (t :chat/busy-wait))
                                      (store/new-graph! goal {:personal? true :ontology fold/learning-model-id})
                                      (do (chat/new-conversation!)
                                          (set! js/location.hash "#/chat")
                                          (swap! chat/msgs conj {:who :sys :text (t :guide/building {"{goal}" goal})})
                                          ;; read once the new graph has its model's types (the server's answer)
                                          (chat/when-typed!
                                           #(-> (chat/attach-doc! (assoc d :file f))
                                                (.then (fn [_] (chat/send! goal)))
                                                (.then (fn [_] (chat/add-build-card! goal)))
                                                (.catch (fn [e] (swap! chat/msgs conj {:who :sys :text (str (t :chat/error-prefix) (ex-message e))})))))))))
                           (.catch (fn [e] (say! (t :guide/build-unreadable {"{name}" (.-name f) "{error}" (ex-message e)})))))))))
           (.click input)))})

;; --- views: the assistant controls what the map shows (wiki/Views.md § The assistant) ---
;; The steps change no knowledge — only the map's draft scene, undone by
;; view-back — so they run at once (:auto), like reads. A view is stored
;; only when the user asks (the prompt says so); deleting one is an action.

(defn- said
  "The user's last message in the author chat."
  []
  (some #(when (= :user (:who %)) (:text %)) (reverse @chat/msgs)))

;; the requests that built the draft on screen — a view saved through the
;; assistant keeps them as its prompt, so «Ask again» can rebuild it
(defonce ^:private asked (atom nil))   ; {:gid :prompts [text …]}

(defn- note-ask!
  "The user's message joins the draft's requests; `fresh?` (a new scene) starts them anew."
  [fresh?]
  (when-let [s (said)]
    (let [gid @store/current]
      (swap! asked (fn [a] (if (or fresh? (not= gid (:gid a)))
                             {:gid gid :prompts [s]}
                             (cond-> a (not= s (peek (:prompts a))) (update :prompts conj s))))))))

(defn- draft-prompt []
  (let [{:keys [gid prompts]} @asked
        s (if (and (= gid @store/current) (seq prompts)) (str/join "\n" prompts) (said))]
    (some-> s (subs 0 (min 4000 (count s))))))

;; view calls of one round run in order: a name is resolved (a search)
;; before its step, and the next call's step must come after it
(defonce ^:private queue (atom (p/resolved nil)))
(defn- in-order [f]
  (let [pr (p/then @queue (fn [_] (f)))]
    (reset! queue (p/catch pr (constantly nil)))
    pr))

(defn- low [s] (str/lower-case (str/trim (str s))))

(defn- resolve-node
  "A node named by its id or its name → a promise of {:id} | {:candidates
   [[id title] …]} | {:none q}: an id or an exact title of the open graph (or
   of the scene) first, then the server's search over the whole graph (a
   windowed one too). Several fit → the candidates: the model asks, never guesses."
  [q]
  (let [q (str/trim (str q)) kg (store/kg) skg (scene/kg)
        exact (fn [g] (keep (fn [[id c]] (when (= (low q) (low (:title c))) id)) (:concepts g)))
        ex (vec (distinct (concat (exact kg) (exact skg))))
        tt #(or (get-in kg [:concepts % :title]) (get-in skg [:concepts % :title]) %)]
    (cond
      (str/blank? q) (p/resolved {:none q})
      (or (get-in kg [:concepts q]) (get-in skg [:concepts q])) (p/resolved {:id q})
      (= 1 (count ex)) (p/resolved {:id (first ex)})
      (seq ex) (p/resolved {:candidates (mapv (juxt identity tt) ex)})
      :else
      (-> (p/let [hits (sync/search @store/current q 12)
                  tops (->> hits
                            (keep (fn [{:keys [id class title parent]}]
                                    (if (= "concepts" class) [id title] (when parent [parent (tt parent)]))))
                            (reduce (fn [acc [id :as h]] (if (some #(= id (first %)) acc) acc (conj acc h))) []))
                  hit (filter #(= (low q) (low (second %))) tops)]
            (cond (empty? tops) {:none q}
                  (= 1 (count tops)) {:id (ffirst tops)}
                  (= 1 (count hit)) {:id (ffirst hit)}
                  :else {:candidates (vec (take 6 tops))}))
          (p/catch (fn [_] {:none q}))))))

(defn- unresolved
  "What the model reads when names did not resolve: the ambiguous ones with
   their candidates, the ones nothing matched."
  [rs]
  (str/join "\n" (for [[q {:keys [candidates none]}] rs :when (or candidates none)]
                   (if candidates
                     (str "«" q "» is ambiguous — ask the user which one (do not guess):\n"
                          (str/join "\n" (for [[id tt] candidates] (str "  " id " — " tt))))
                     (str "nothing in this graph is named «" q "» — ask the user")))))

(defn- with-nodes
  "Resolve names `qs`, then `(f ids)`; when one is ambiguous or unknown
   nothing changes and the model reads why."
  [qs f]
  (p/let [rs (p/all (map resolve-node qs))]
    (let [rs (map vector qs rs)]
      (if (every? (comp :id second) rs)
        (f (mapv (comp :id second) rs))
        (unresolved rs)))))

(defn- step-note
  "What the last step found or could not do, in a line."
  [{:strs [step reason missing paths hits meaning more total border cycles topics] n "count" :as step-info} tt]
  (cond
    (= "cycles" step) (if (zero? (or n 0))
                        "no cycles: no node can be reached back from itself along the links"
                        (str n (if (= 1 n) " cycle" " cycles") ", " topics " nodes on them; biggest first, each in the order its links run: "
                             (str/join "; " (for [c (take 5 cycles)] (str (str/join " → " (map tt (take 8 c))) (when (> (count c) 8) " …"))))
                             (when (> (count cycles) 5) (str "; … " (- (count cycles) 5) " more"))))
    (seq (get step-info "problems")) (str "it found nothing: " (str/join "; " (get step-info "problems")))
    (get step-info "table") (let [{:strs [columns rows]} (get step-info "table")
                                  cell #(if (map? %) (str (get % "title") " (" (get % "id") ")") (str %))]
                              (str "a table, " (count rows) " row" (when (not= 1 (count rows)) "s") " (shown under the view bar):\n"
                                   (str/join " | " columns) "\n"
                                   (str/join "\n" (for [r (take 30 rows)] (str/join " | " (map cell r))))
                                   (when (> (count rows) 30) (str "\n… " (- (count rows) 30) " more"))))
    reason (str "it could not: " reason)
    (seq missing) (str "not found: " (str/join ", " missing))
    (seq paths) (str "chains (" (count paths) "): "
                     (str/join "; " (for [ch paths] (str/join " → " (map tt ch)))))
    (= "find" step) (str (count hits) " found" (when (false? meaning) " — by words only (meaning search is not available yet)"))
    (and (number? more) (pos? more)) (str more " more neighbours left out (raise limit to see them)")
    total (str total " match in all")
    (seq border) (str "its border: " (str/join ", " (for [{:strs [name links]} border] (str name " · " links))))))

(defn- scene-text
  "What the map shows now, for the model: the nodes (titles and ids), the
   steps in words, links among them, what leads out, what the last step found."
  [a]
  (cond
    (nil? a) "the map is Home: the whole graph as usual (no view on)"
    (:error a) (str "the map could not show it: " (:error a))
    :else
    (let [{:strs [ids steps hidden truncated]} (:scene a) kg (:kg a) in (set ids) n (count ids)
          tt #(or (get-in kg [:concepts % :title]) (get-in (store/kg) [:concepts % :title]) %)
          links (count (filter #(and (in (:from %)) (in (:to %)) (not= :grounded-in (:type %))) (:edges kg)))
          {:keys [saved dirty?]} (scene/current)]
      (str/join "\n"
                (remove nil?
                        [(str "the map now shows " n " node" (when (not= 1 n) "s")
                              (if (and saved (not dirty?)) (str " — the saved view «" (:title saved) "»") " (a draft, not saved)")
                              (when (pos? n) ": ") (str/join ", " (map #(str (tt %) " (" % ")") (take 30 ids)))
                              (when (> n 30) (str " … and " (- n 30) " more")))
                         (str "steps: " (ui/step-words (scene/recipe)))
                         (str "links among them: " links)
                         (when (seq hidden)
                           (str "more links lead out of the view from: "
                                (str/join ", " (for [[id k] (take 8 (sort-by (comp - val) hidden))] (str (tt id) " +" k)))))
                         (when truncated (str "cut at " n " of " truncated " nodes"))
                         (step-note (peek steps) tt)])))))

(defn- stepped
  "Run step `f` (a promise of the scene's answer) and say what the map shows;
   `fresh?` — this step starts a new scene (its request starts the prompt anew)."
  [fresh? f]
  (note-ask! (or fresh? (not (scene/on?))))
  (p/then (f) scene-text))

(defn- view-step
  "A view tool's handler: its calls run in order (`in-order`)."
  [args->call]
  (fn [_ args] (in-order #(args->call args))))

(defn- num [v lo hi] (when (number? v) (max lo (min hi (js/Math.round v)))))

(tools/register!
 {:name "view-show" :confirm :auto
  :args {:nodes ["id or name" "…"]}
  ;; i18n-ignore
  :doc "показать на карте ТОЛЬКО эти узлы (по id или названию) — новый вид вместо того, что на карте"
  :handler (view-step (fn [{:keys [nodes]}]
                        (let [qs (if (sequential? nodes) nodes (when nodes [nodes]))]
                          (if (empty? qs) "name the nodes to show"
                              (with-nodes qs #(stepped true (fn [] (scene/show! %))))))))})

(tools/register!
 {:name "view-expand" :confirm :auto
  :args {:node "id or name" :relation "relation id (optional)" :direction "out|in|both" :depth 1 :limit 50}
  ;; i18n-ignore
  :doc "добавить на карту узел и его соседей (можно только по одной связи, в одну сторону, глубина 1–3, не больше limit)"
  :handler (view-step (fn [{:keys [node relation direction depth limit]}]
                        (with-nodes [node]
                          (fn [[id]] (stepped false #(scene/expand! id (cond-> {}
                                                                         (seq (str relation)) (assoc :relation (str relation))
                                                                         (#{"out" "in" "both"} direction) (assoc :direction direction)
                                                                         (num depth 1 3) (assoc :depth (num depth 1 3))
                                                                         (num limit 1 2000) (assoc :limit (num limit 1 2000)))))))))})

(tools/register!
 {:name "view-path" :confirm :auto
  :args {:from "id or name" :to "id or name" :max_length 6 :relation "relation id (optional)"}
  ;; i18n-ignore
  :doc "как связаны два узла: кратчайшие цепочки между ними на карте (сервер ищет по всему графу; если пути нет в max_length звеньев — скажет почему)"
  :handler (view-step (fn [{:keys [from to max_length relation]}]
                        (with-nodes [from to]
                          (fn [[a b]] (stepped false #(scene/path! a b (cond-> {}
                                                                         (num max_length 1 12) (assoc :max-length (num max_length 1 12))
                                                                         (seq (str relation)) (assoc :relation (str relation)))))))))})

(tools/register!
 {:name "view-select" :confirm :auto
  :args {:type "node type id" :where {:field "value | [values] | {min max}"} :limit 200}
  ;; i18n-ignore
  :doc "добавить на карту узлы одного типа, по значениям полей (where); типы и поля — describe-ontology"
  :handler (view-step (fn [{:keys [type where limit]}]
                        (if (str/blank? (str type)) "name the type (describe-ontology lists them)"
                            (stepped false #(scene/select! (str type)
                                                           (cond-> {}
                                                             (map? where) (assoc :where (into {} (map (fn [[k v]] [(name k) v])) where))
                                                             (num limit 1 2000) (assoc :limit (num limit 1 2000))))))))})

(tools/register!
 {:name "query-help" :confirm :auto
  :args {}
  ;; i18n-ignore
  :doc "справка по языку запросов и фильтров — прочитай перед первым запросом или фильтром"
  :handler (fn [_ _] query/reference)})

(tools/register!
 {:name "view-query" :confirm :auto
  :args {:query "MATCH … RETURN … (the view query language)"}
  ;; i18n-ignore
  :doc "показать на карте вид, заданный ЗАПРОСОМ (подмножество Cypher/GQL); запрос сначала проверяется по онтологии — ошибки вернутся, исправь и повтори; вид — черновик, как всегда"
  :handler (view-step (fn [{:keys [query]}]
                        (let [{:keys [problems]} (filters/check-view (str query))]
                          (if problems
                            (str "the query does not fit — fix it and call view-query again:\n" (str/join "\n" (map :msg problems)))
                            (stepped true #(filters/run-query! (str query)))))))})

(tools/register!
 {:name "filter-propose" :confirm :auto
  :args {:title "the filter's short name" :text "the condition in the filter language" :why "one line for the user, optional"}
  ;; i18n-ignore
  :doc "предложить пользователю ФИЛЬТР карточкой: он сам поправит текст, применит к карте или сохранит; текст сначала проверяется по онтологии"
  :handler (fn [_ args] (if (str/blank? (str (:text args))) "say the filter's text" (filters/propose! args)))})

(tools/register!
 {:name "tile-propose" :confirm :auto
  :args {:title "the tile's short name" :query "a query of the view language (count, fields, nodes)" :graph "the graph's URN, optional (the open one)"
         :display "number | list | table | bar | map, optional (chosen by the answer's shape)" :why "one line for the user, optional"}
  ;; i18n-ignore
  :doc "предложить пользователю ПЛИТКУ для его Главной (число, список, таблица, столбцы) карточкой: запрос сначала проверяется и выполняется сервером, пользователь видит превью, правит запрос и добавляет"
  :handler (fn [_ args] (if (str/blank? (str (:query args))) "say the tile's query" (home/propose! args)))})

(tools/register!
 {:name "filter-list" :confirm :auto
  :args {}
  ;; i18n-ignore
  :doc "сохранённые фильтры онтологии этого графа: название и текст"
  :handler (fn [_ _]
             (-> (p/let [fs (filters/list!)]
                   (if (seq fs)
                     (str/join "\n" (for [f fs] (str "«" (:title f) "»: " (:text f) (when (seq (:problems f)) (str " — BROKEN: " (str/join "; " (:problems f)))))))
                     "no saved filters for this graph's ontology"))
                 (p/catch (fn [e] (str "the server did not answer: " (ex-message e))))))})

(tools/register!
 {:name "view-find" :confirm :auto
  :args {:query "words" :scope "graph|view" :limit 20}
  ;; i18n-ignore
  :doc "найти узлы, СВЯЗАННЫЕ с понятием (слова и смысл: «деплой» найдёт и «выкатку»): scope graph — по всему графу, найденное добавляется на карту; scope view — только среди того, что на карте, и карта сужается до найденного"
  :handler (view-step (fn [{:keys [query scope limit]}]
                        (cond
                          (str/blank? (str query)) "say what to find"
                          (= "view" scope)
                          (if-let [in (some-> (scene/info) (get "ids") set)]
                            (p/let [hits (sync/search @store/current (str query) 200)]
                              (let [ids (vec (distinct (keep (fn [{:keys [id class parent]}]
                                                               (let [c (if (= "concepts" class) id parent)] (when (in c) c)))
                                                             hits)))]
                                (if (empty? ids)
                                  (str "nothing on the map matches «" query "» (searched only this view; scope graph searches the whole graph)")
                                  (stepped false #(scene/show! ids)))))
                            "no view is on: the map shows the whole graph — use scope graph")
                          :else (stepped false #(scene/find! (str query) (cond-> {} (num limit 1 200) (assoc :limit (num limit 1 200))))))))})

(tools/register!
 {:name "view-cycles" :confirm :auto
  :args {:relation "relation id (optional)"}
  ;; i18n-ignore
  :doc "показать узлы, лежащие на циклах (циклические связи: из узла можно по связям вернуться в него же) — новый вид, каждый цикл кольцом; можно только по одной связи"
  :handler (view-step (fn [{:keys [relation]}] (stepped true #(scene/cycles! (not-empty (str relation))))))})

(tools/register!
 {:name "view-galaxy" :confirm :auto
  :args {:hub "id or name of the galaxy's hub" :border true}
  ;; i18n-ignore
  :doc "показать целую галактику (кластер) вокруг узла-хаба, с пограничными узлами соседних галактик"
  :handler (view-step (fn [{:keys [hub border]}]
                        (with-nodes [hub] (fn [[id]] (stepped false #(scene/galaxy! id (when (false? border) {:border false})))))))})

(tools/register!
 {:name "view-hide" :confirm :auto
  :args {:nodes ["id or name"] :type "node type id (optional)"}
  ;; i18n-ignore
  :doc "убрать с карты эти узлы (или все узлы типа type)"
  :handler (view-step (fn [{:keys [nodes type]}]
                        (let [qs (if (sequential? nodes) nodes (when nodes [nodes]))
                              opts (when (seq (str type)) {:type (str type)})]
                          (cond
                            (seq qs) (with-nodes qs #(stepped false (fn [] (scene/hide! % opts))))
                            opts (stepped false #(scene/hide! nil opts))
                            :else "name the nodes or the type to hide"))))})

(tools/register!
 {:name "view-back" :confirm :auto
  :args {}
  ;; i18n-ignore
  :doc "вернуть карту к предыдущему виду (шаг назад)"
  :handler (view-step (fn [_] (if (scene/can-back?) (p/then (scene/back!) scene-text) "nothing to go back to")))})

(tools/register!
 {:name "view-home" :confirm :auto
  :args {}
  ;; i18n-ignore
  :doc "вернуть обычную карту всего графа (черновик вида не теряется — view-back вернёт)"
  :handler (view-step (fn [_] (p/then (scene/home!) (fn [_] (scene-text nil)))))})

(tools/register!
 {:name "view-current" :confirm :auto
  :args {}
  ;; i18n-ignore
  :doc "что сейчас на карте: узлы (названия и id), шаги словами, сохранён ли вид — чтобы понять «это», «эти», «его соседи»"
  :handler (view-step (fn [_]
                        (cond (not (scene/on?)) (scene-text nil)
                              (scene/kg) (scene-text {:scene (scene/info) :kg (scene/kg)})
                              :else "the view is still being drawn — ask again in a moment")))})

(defn- view-line [{:keys [id title pinned prompt recipe]}]
  (str id " — «" title "»" (if pinned " [pinned for everyone]" " [personal]")
       " — steps: " (ui/step-words recipe)
       (when (seq prompt) (str " — asked: «" (first (str/split-lines prompt)) "»"))))

(defn- find-view
  "The open graph's view named by its id or title (listed first): a promise
   of {:view} | {:candidates [view …]} | {:none q}."
  [q]
  (p/let [vs (scene/views!)]
    (let [q (low q)
          by (fn [f] (seq (filter #(= q (low (f %))) vs)))
          hit (or (by :id) (by :title) (seq (filter #(str/includes? (low (:title %)) q) vs)))]
      (cond (= 1 (count hit)) {:view (first hit)}
            (seq hit) {:candidates hit}
            :else {:none q}))))

(defn- with-view [q f]
  (-> (p/let [{:keys [view candidates]} (find-view q)]
        (cond view (f view)
              candidates (str "several views match «" q "» — ask the user which:\n" (str/join "\n" (map view-line candidates)))
              :else (str "no view «" q "» (view-list lists them)")))
      (p/catch (fn [e] (str "the server did not answer: " (ex-message e))))))

(defn- cap [s n] (let [s (str/trim (str s))] (subs s 0 (min n (count s)))))

(tools/register!
 {:name "view-save" :confirm :auto
  :args {:title "the view's name" :pinned false}
  ;; i18n-ignore
  :doc "сохранить вид, который сейчас на карте, — ТОЛЬКО когда пользователь сам просит сохранить; pinned true — закрепить для всех («для команды»)"
  :handler (view-step (fn [{:keys [title pinned]}]
                        (cond
                          (not (scene/on?)) "nothing to save: the map is Home — build a view first"
                          (str/blank? (str title)) "say the view's title"
                          :else (-> (p/let [v (scene/save! (cap title 200) {:pinned (when (some? pinned) (boolean pinned)) :prompt (draft-prompt)})]
                                      (str "saved: " (view-line v) " — its address #/v/" (:id v)))
                                    (p/catch (fn [e] (str "could not save: " (ex-message e))))))))})

(tools/register!
 {:name "view-list" :confirm :auto
  :args {}
  ;; i18n-ignore
  :doc "сохранённые виды этого графа: свои и закреплённые для всех"
  :handler (fn [_ _]
             (-> (p/let [vs (scene/views!)]
                   (if (seq vs) (str/join "\n" (map view-line vs)) "no saved views for this graph"))
                 (p/catch (fn [e] (str "the server did not answer: " (ex-message e))))))})

(tools/register!
 {:name "view-open" :confirm :auto
  :args {:view "view id or title"}
  ;; i18n-ignore
  :doc "открыть сохранённый вид на карте (его шаги заново — на граф, каким он стал)"
  :handler (view-step (fn [{:keys [view]}]
                        (with-view view (fn [v] (reset! asked nil) (p/then (scene/open! v) scene-text)))))})

(tools/register!
 {:name "view-rename" :confirm :auto
  :args {:view "view id or title" :title "the new title"}
  ;; i18n-ignore
  :doc "переименовать сохранённый вид"
  :handler (fn [_ {:keys [view title]}]
             (if (str/blank? (str title)) "say the new title"
                 (with-view view (fn [v] (p/then (scene/rename! v (cap title 200)) #(str "renamed: " (view-line %)))))))})

(tools/register!
 {:name "view-pin" :confirm :auto
  :args {:view "view id or title" :pinned true}
  ;; i18n-ignore
  :doc "закрепить сохранённый вид для всех (pinned true) или снять закрепление (false)"
  :handler (fn [_ {:keys [view pinned]}]
             (with-view view (fn [v] (p/then (scene/pin! v (not (false? pinned))) #(str "done: " (view-line %))))))})

(defn- listed-view [q]
  (some #(when (or (= (str q) (:id %)) (= (low q) (low (:title %)))) %) (get @scene/listed @store/current)))

(tools/register!
 {:name "view-delete" :confirm :action
  :args {:view "view id from view-list"}
  ;; i18n-ignore
  :doc "удалить сохранённый вид (граф не меняется); сначала view-list"
  :label (fn [_ {:keys [view]}] (when-let [v (listed-view view)] (t :chat/action-delete-view {"{title}" (cap (:title v) 60)})))
  :run (fn [_ {:keys [view]}] (when-let [v (listed-view view)] (scene/delete! v)))})
