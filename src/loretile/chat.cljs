(ns loretile.chat
  "M0.3 intake chat — the assistant door (wiki/Authoring.md).
   Dump text → LLM proposes concepts/edges/objects/questions as CARDS →
   author accepts/edits/discards → same events as the manual door.
   The LLM returns strict JSON ops; cards render from data — the model
   never touches the fold directly."
  (:require [cljs.reader]
            [clojure.string :as str]
            [promesa.core :as p]
            [reagent.core :as r]
            [loretile.a2ui :as a2ui]
            [loretile.design :as design]
            [loretile.graph-tools :as gt]
            [loretile.typing :as typing]
            [loretile.fields :as fields]
            [loretile.final :as final]
            [loretile.fold :as fold]
            [loretile.ops :as ops]
            [loretile.icons :as icons]
            [loretile.llm :as llm]
            [loretile.llm-wire :as wire]
            [loretile.palette :as palette]
            [loretile.profile :as profile]
            [loretile.reading :as reading]
            [loretile.blobs :as blobs]
            [loretile.context :as context]
            [loretile.handles :as handles]
            [loretile.memory :as memory]
            [loretile.msgtext :as msgtext]
            [loretile.complete :as complete]
            [loretile.conversations :as conv]
            [loretile.exercise :as ex]
            [loretile.identity :as ident]
            [loretile.schema :as schema]
            [loretile.session :as session]
            [loretile.tour :as tour]
            [loretile.scene :as scene]
            [loretile.store :as store]
            [loretile.sync :as sync]
            [loretile.tools :as tools]
            [loretile.vectors :as vectors]
            [loretile.i18n :as i18n :refer [t tn]]))

(defonce msgs (r/atom []))        ; {:who :user|:llm|:sys :text}
;; the open SITTING's identity and what lives only in memory with it — its big
;; results (tools/results-store): a new object for every sitting loaded, so an
;; answer that arrives after a switch knows it is another's
(defonce ^:private sitting (atom {:results (tools/results-store)}))
(defonce cards (r/atom []))       ; proposal cards awaiting decision
(defonce busy (r/atom false))
(defonce doc (r/atom nil))        ; attached document {:name :pages :text}
;; the A2UI surfaces of this sitting's answers (loretile.a2ui): rebuilt from
;; the stored messages (their :ui) whenever a sitting is loaded
(defonce surfaces (r/atom {}))
;; the graph this sitting's cards belong to — accepting them into another
;; graph attached drafts to topics that do not exist there
(defonce graph (r/atom nil))
(defonce focus (r/atom nil))     ; {:kind :topic|:course :id} last in the author's view
;; another graph's topic is not «this topic»
(defonce ^:private focus-clear
  (add-watch store/current ::focus (fn [_ _ o n] (when (not= o n) (reset! focus nil)))))
(defonce decided (r/atom 0))      ; cards resolved since the pile started: the progress
;; while a document is read: {:i :n :from :to :step} of the part being read, and
;; for the progress card {:name :pages :started (ms) :parts [{:from :to :status
;; :done|:reading|:failed|:waiting :error}] :found {:topics n …}} (`show!`)
(defonce progress (r/atom nil))
;; a long document's reading, kept with the sitting until every part is read —
;; a reload, Stop or an error mid-way leaves its unread parts to continue
;; (`continue-reading!`). Never the text: that is the graph's source.
;; {:graph :kind :data|:model :source :name :pages :said :changeset? :extent (how much was read, `doc-extent`)
;;  :perspective :own (what a model read describes — the file card's choice, `perspective-block`)
;;  :cuts [[at cap upto]] (re-cuts, `cut-parts`) :parts [{:from :to :status}]}
(defonce reading (r/atom nil))
(defonce run (r/atom nil))       ; the sitting's server session (a run reading documents there): {:session :graph :title :state :parts :done :candidates :offered?}
;; its graph deleted (or forgotten here, sync/prune!): nothing left to continue into
(defonce ^:private reading-gone
  (add-watch store/graphs ::reading
             (fn [_ _ _ gs] (when-let [g (:graph @reading)] (when-not (some #(= g (:id %)) gs) (reset! reading nil))))))
(defonce ^:private stop? (atom false))
;; kintale's chat-panel window chrome: :min (title strip) | :normal
;; (right column) | :max (the whole width, map hidden)
(defonce size (r/atom :normal))

;; --- sessions (kintale.session) ---------------------------------------------
;; the sitting autosaves, debounced, whenever any of its three atoms move;
;; restoring sets a flag so the restore itself is not written back

(defonce ^:private restoring? (atom false))
(defonce ^:private save-timer (atom nil))

(defonce onto (r/atom nil))       ; the ontology interview (wiki/Profiles.md §CQ): {:graph :asks :story :accepted}
;; how this sitting's cards were decided, {card-key :accepted|:rejected} — the
;; conversation the model reads names each card's outcome (loretile.context)
(defonce outcomes (r/atom {}))
;; a compaction running in the background (`compact!`): the composer stays open
(defonce compacting (r/atom false))

;; a card's document (the file card, the fill step) is saved without its text
;; — up to `max-doc-chars`, it would fill the browser's storage, kept with every
;; shelved sitting; `with-text` reads it back from the graph's source
(defn- slice [] {:msgs @msgs
                 :cards (mapv #(cond-> % (get-in % [:data :doc :source-id]) (update-in [:data :doc] dissoc :text)) @cards)
                 :doc (some-> @doc (dissoc :file)) :graph @graph :decided @decided :onto @onto
                  :reading @reading :outcomes @outcomes :choice @llm/choice :run @run})

(defn- schedule-save! []
  (when-not @restoring?
    (some-> @save-timer js/clearTimeout)
    (reset! save-timer (js/setTimeout #(session/save-current! (slice)) 700))))

(defonce ^:private autosave
  (doseq [a [msgs cards doc graph decided onto reading outcomes llm/choice run]] (add-watch a ::autosave (fn [_ _ _ _] (schedule-save!)))))

(defn- flush-save!
  "Shelving reads STORAGE, so a sitting whose debounced save has not fired
   yet would be shelved as its previous state — write it now."
  []
  (some-> @save-timer js/clearTimeout)
  (reset! save-timer nil)
  (when (seq @msgs) (session/save-current! (slice))))

(declare watch-run! say!)

(defn- load-sitting! [s]
  (reset! restoring? true)
  (reset! msgs (vec (:msgs s))) (reset! cards (vec (:cards s))) (reset! doc (:doc s))
  (reset! graph (:graph s)) (reset! decided (or (:decided s) 0)) (reset! onto (:onto s))
  (reset! reading (:reading s)) (reset! outcomes (or (:outcomes s) {}))
  (reset! llm/choice (:choice s))
  (reset! run (:run s))
  (reset! surfaces (a2ui/replay (:msgs s)))
  (reset! sitting {:results (tools/results-store)})   ; a big result's handle is its sitting's
  (reset! restoring? false)
  ;; a server run this sitting started: followed again (a reload, a closed tab)
  (when (and @run (not (:offered? @run))) (watch-run!)))

(declare refresh-models!)

(defn restore!
  "Put the last sitting back exactly as it was left. Once, at boot. A
   sitting on a model of its own asks whether it is still offered."
  []
  (when-let [cur (:current (session/load!))]
    (when (seq (:msgs cur))
      (load-sitting! cur)
      (when (:choice cur) (refresh-models!)))))

(defn- say-busy!
  "Something is asked while a call runs: say what runs — a document's
   reading by its part, with Stop on its progress card — never silence
   (2026-12-09: Send did nothing while a PDF was read). Said once in a row."
  []
  (let [{:keys [name i n]} @progress
        s (if (and name (> (or n 0) 1))
            (t :chat/busy-reading {"{name}" name "{i}" (inc (or i 0)) "{n}" n})
            (t :chat/busy-wait))]
    (when (not= s (:text (peek @msgs))) (swap! msgs conj {:who :sys :text s}))
    nil))

(defn- refuse-busy!
  "A sitting is not swapped while a call runs in it: the running intake
   kept adding its cards to whichever sitting was open by then — a shelved
   sitting of another graph, accepted there (review 2026-10-16 A10)."
  []
  (say-busy!))

(defn new-conversation!
  "The sitting goes to the shelf, the panel starts empty. Nothing is
   deleted. true when done; refused while a call runs."
  []
  (if @busy
    (refuse-busy!)
    (do (flush-save!)
        (session/archive-current!)
        (load-sitting! nil)
        true)))

(defn open-past!
  "Palette → a shelved sitting becomes the open one; the open one is shelved."
  [{:keys [at current?]}]
  (cond
    current? nil
    @busy (refuse-busy!)
    :else (do (flush-save!)
              (when-let [pick (session/open-archived! at)] (load-sitting! pick)))))

(def past-sessions session/past)

(defn open-proposal!
  "A ghost on the map → the sitting whose card proposed it, shelved or not."
  [id]
  (let [mine? (fn [cs] (some #(and (= :concept (:card %)) (= id (get-in % [:data :id]))) cs))]
    (when-not (mine? @cards)
      (when-let [s (session/find-archived #(mine? (:cards %)))]
        (open-past! {:at (:at s)})))))

(defn foreign?
  "Are the open cards from a graph other than the open one?"
  []
  (boolean (and @graph (seq @cards) (not (store/append-to? @graph)))))

;; the composer's text put back (`start-own!`): what was typed is never lost
(defonce ^:private refill (r/atom nil))

(defn- offer-copy!
  "The open graph is read-only (a shared example's original, a viewer's):
   nothing is written and nothing thrown away (public issues #5, #18) — what
   was asked or decided waits in ONE card offering «Duplicate and continue»
   (`copy-and-continue!` runs `then` in the copy) or «Start a new graph»
   (`start-own!`, the typed words back in the composer). `then`: {:accept
   card} | {:triage card} | {:compose true} | {:gap [node cq]} | {:intake
   said :typed text}."
  [then]
  (reset! graph @store/current)
  (swap! cards (fn [cs] (conj (vec (remove #(= :read-only (:card %)) cs))
                              {:card :read-only :data {:id "read-only" :then then}})))
  nil)

;; --- pdf --------------------------------------------------------------------
;; pdf.js lives as committed assets in public/js (offline, deterministic),
;; loaded lazily via native dynamic import — the bundle never carries it.

;; a document is read in parts of chunk-chars: one reply per part stays well
;; under a provider's output limit, and the author watches a progress bar
;; instead of a spinner. The cost is ASKED, never cut in silence (2026-12-09:
;; a 154k-char PDF was cut at 100k with a line saying so): the file card names
;; the size, the parts and the tokens and offers «Read all» or only the first
;; `first-chars`. max-doc-chars is only a safety limit — continue reading and
;; the rolling digest make long reads workable.
(def ^:private max-doc-chars 1000000)
(def ^:private first-chars 100000)
(def ^:private chunk-chars 20000)
;; about what a reading costs per character of material: chars/4 for the
;; material, × 3 for the prompt around each part (instruction, digest, the
;; graph's types) and the replies
(def ^:private tokens-per-char 0.75)
;; a part shorter than this is not split again when its reply is cut off
(def ^:private min-split-chars 3000)

(defn- doc-cost "About how many tokens reading `chars` characters costs." [chars]
  (js/Math.ceil (* tokens-per-char chars)))

(defn- over-budget?
  "Would reading document `d` whole cost more than today's budget has left?"
  [d]
  (let [left (llm/left-today)]
    (boolean (and left (> (doc-cost (count (:text d))) left)))))

(defn- fmt-n "A number as the page's language writes it: 180 110, 180,110, 180.110." [n]
  (.toLocaleString n (name @i18n/locale)))

(defn- size-line
  "«154 340 characters · 8 parts · about 115 755 tokens of today's assistant
   limit (284 245 left)» — or «— more than is left today» past the budget."
  [chars parts]
  (let [n fmt-n cost (doc-cost chars) left (llm/left-today)]
    (str (t :chat/doc-size {"{chars}" (n chars) "{parts}" parts "{tokens}" (n cost)})
         (when left (t (if (> cost left) :chat/doc-over-budget :chat/doc-left) {"{left}" (n left)})))))

(defn- doc-extent
  "The text a reading takes of `text`: all of it, its first n characters
   ({:first n}) or a PDF's pages from–to ({:pages [a b]}, by its [стр. N]
   marks)."
  [text {n :first pages :pages}]
  (cond
    n (subs text 0 (min n (count text)))
    pages (let [[a b] pages]
            ;; i18n-ignore — the [стр. N] marks read-file writes
            (->> (str/split text #"\n(?=\[стр\. \d+\])")
                 ;; i18n-ignore
                 (filter #(when-let [[_ p] (re-find #"^\[стр\. (\d+)\]" %)] (<= a (js/parseInt p) b)))
                 (str/join "\n")))
    :else text))

(defonce ^:private pdfjs (atom nil))

(defn- asset-url [rel]
  ;; relative to the DOCUMENT, not the site root: the app lives at /app/
  ;; in production and at / under the dev server
  (.-href (js/URL. rel (.-baseURI js/document))))

(defn- load-pdfjs! []
  (or @pdfjs
      (reset! pdfjs
              (-> ((js/Function "u" "return import(u)") (asset-url "js/pdf.min.mjs"))
                  (p/then (fn [^js lib]
                            (set! (.. lib -GlobalWorkerOptions -workerSrc)
                                  (asset-url "js/pdf.worker.min.mjs"))
                            lib))))))

(defn- page-text [^js pdf n]
  (-> (.getPage pdf n)
      (p/then (fn [^js page] (.getTextContent page)))
      (p/then (fn [^js tc] (->> (.-items tc) (map (fn [^js it] (.-str it))) (str/join " "))))))

(defn extract-pdf!
  ;; i18n-ignore
  "File → promise of {:name :pages :text}, text page-marked with [стр. N]."
  [^js file]
  (p/let [^js lib (load-pdfjs!)
          buf (.arrayBuffer file)
          ^js pdf (.-promise (.getDocument lib #js {:data buf}))
          texts (p/all (map #(page-text pdf %) (range 1 (inc (.-numPages pdf)))))]
    {:name (.-name file) :pages (.-numPages pdf)
     ;; i18n-ignore — the [стр. N] convention the model is told about
     :text (str/join "\n" (map-indexed (fn [i t] (str "[стр. " (inc i) "] " t)) texts))}))

(defn- content-id
  "src-<12 hex of sha-256 over the text>: the same document attached twice
   is one source (wiki/Authoring.md file layout: sources/{content-hash})."
  [text]
  (p/let [d (blobs/sha-256 (.encode (js/TextEncoder.) text))]
    (str "src-" (blobs/hex (take 6 d)))))

;; --- a new version of a document already in the graph (decided 2026-10-02, #7)
;; Sources are content-addressed, so a new version is a new source; the
;; material written so far stays grounded in the old one. The chat asks
;; whether the upload IS a new version, then asks per topic: patch or
;; material? — a card each, no diff engine.

(defn- name-key
  "A document name without its extension, version marks and punctuation:
   «Handbook v2.pdf», «handbook (2).md» and «Handbook_2026-09.pdf» meet."
  [s]
  (-> (str/lower-case (str s))
      (str/replace #"\.[a-z0-9]{1,5}$" "")
      ;; version words a file name may carry, anchored on separators: without
      ;; the u flag \b does not see Cyrillic letters. i18n-ignore (not UI copy):
      (str/replace #"(^|[\s_(\-])(v|ver|version|rev|fassung|entwurf|ред|изд)\.?\s*\d+" " ")
      ;; marks without a number: «Handbuch final», «Handbuch neu», «Entwurf»
      (str/replace #"(^|[\s_(\-])(final|neu|entwurf)(?=$|[\s_)\-.])" " ")
      (str/replace #"\(\d+\)|\d{4}[-._]\d{2}([-._]\d{2})?|[_\-.]\d+$" " ")
      (str/replace #"[\s_\-.,()\[\]]+" " ")
      str/trim))

(defn- one-word-more?
  "Is `longer` `shorter` plus ONE more word («Handbook» → «Handbook
   updated»)? A longer tail names another document: «procurement» →
   «procurement tips for submitting a zip request» asked «a new version?»
   on every page of a handbook section (corpus test 2026-10-21)."
  [longer shorter]
  (and (str/starts-with? longer (str shorter " "))
       (let [tail (str/trim (subs longer (count shorter)))]
         (and (seq tail) (not (str/includes? tail " "))))))

(defn- version-candidates
  "Sources the new upload could be a new version of, best first."
  [kg new-id new-name]
  (let [k (name-key new-name)]
    (->> (:sources kg)
         (keep (fn [[id src]]
                 (let [k2 (name-key (:title src))]
                   (when (and (not= id new-id) (>= (min (count k) (count k2)) 4)
                              (or (= k k2) (one-word-more? k k2) (one-word-more? k2 k)))
                     [id (:title src) (if (= k k2) 0 1)]))))
         (sort-by #(nth % 2)) (mapv (fn [[id title]] [id title])))))

(defn grounded-topics
  "Topics with material written from this source: their own definition
   (:source-id) or an active object on them (:grounded-in)."
  [kg src]
  (->> (concat (keep (fn [[id c]] (when (= src (:source-id c)) id)) (:concepts kg))
               (keep #(when (and (= src (:grounded-in %)) (= :active (:status %))) (:concept-id %)) (vals (:objects kg))))
       (filter #(get-in kg [:concepts %])) distinct sort vec))

(defn- refuse-claim!
  "The sitting holds undecided cards from another graph: taking it over for
   the open graph would make those cards acceptable here."
  []
  (swap! msgs conj {:who :sys :text (t :chat/claim-refused {"{title}" (store/graph-title @graph)})})
  nil)

(defn- reading-of
  "The unfinished reading of source `src`: this sitting's, or a shelved
   sitting's — traded for this one's, so the shelf keeps whatever was here."
  [src]
  (if (= src (:source @reading))
    @reading
    (when-let [s (session/find-archived #(and (= src (get-in % [:reading :source]))
                                              (store/graph-on-device? (get-in % [:reading :graph]))))]
      (reset! reading (session/trade-reading! (:at s) @reading)))))

(defn attach-doc!
  "The read file becomes this sitting's attachment and the graph's source.
   Promise of true when its next step may follow at once (`attach-file!`);
   false when a question comes first — a new version of a document already
   here (the version card), or the same file whose reading is unfinished
   (continue it, or Send to read it from the start)."
  [{:keys [text pages ^js file] :as d}]
  (p/let [src-id (content-id text)]
    (if (foreign?)
      (do (refuse-claim!) false)
    (let [cut? (> (count text) max-doc-chars)
          ext (or (second (re-find #"\.([A-Za-z0-9]+)$" (:name d))) "bin")
          ref (str src-id "." (.toLowerCase ext))
          version? (atom false)]
      ;; every upload is a source node — provenance is free (Authoring step 1);
      ;; the bytes and the extraction go to the blob store under the hash
      (blobs/put! ref file)
      (blobs/put! (str src-id ".md") text)
      ;; (no graph open: none to be a source of yet — the file card asks what to make of it)
      (when-not (or (nil? @store/current) (get-in (store/kg) [:sources src-id]))
        ;; a NEW source whose name matches one already here: ask before anything
        (when-let [cands (not-empty (version-candidates (store/kg) src-id (:name d)))]
          (when (empty? @cards) (reset! decided 0))
          (reset! graph @store/current)
          (reset! version? true)
          ;; to the FRONT: the pile shows five at a time, and this question
          ;; decides what the rest of the upload means
          (swap! cards #(into [{:card :version-of
                                :data {:id (str "v-" src-id) :new src-id :new-title (:name d) :candidates cands}}]
                              %)))
        (store/append! (ops/add-source {:id src-id :title (:name d) :ref ref})))
      ;; the browser File stays out: it went to the blob store above, and in
      ;; the saved sitting it printed as #object[File …], which nothing can
      ;; read back — the next save then wiped every shelved sitting
      ;; (review 2026-10-16 A2)
      (reset! doc (cond-> (-> d (dissoc :file) (assoc :source-id src-id))
                    cut? (assoc :text (subs text 0 max-doc-chars))))
      (swap! msgs conj {:who :sys
                        :text (str (t :chat/doc-read {"{name}" (:name d)})
                                   (when pages (t :chat/doc-pages {"{n}" pages}))
                                   (t :chat/doc-chars {"{n}" (fmt-n (count text))})
                                   (when cut? (t :chat/doc-truncated {"{n}" (fmt-n max-doc-chars)})))})
      ;; the same file again while its reading is unfinished: continuing is
      ;; offered (the reading's card), sending reads it from the start
      (if-let [r (reading-of src-id)]
        (do (swap! msgs conj {:who :sys :text (t :chat/reading-again {"{name}" (:name r) "{n}" (count (:parts r))
                                                                      "{i}" (count (filter #(#{:done :failed} (:status %)) (:parts r)))})})
            false)
        (not @version?))))))

(def accept-types
  "What the file picker offers — the formats `read-file` can turn into text."
  ".md,.markdown,.txt,.pdf,.docx,.html,.htm,.ttl,.edn")

(defn- zip-entry
  "One file out of a zip archive (a .docx is one), with the browser's own
   DecompressionStream — no library. Stored (0) and deflate (8) entries,
   which is what Word, LibreOffice and Google Docs write. Promise of the
   entry's text, or nil when the archive has no such entry."
  [^js buf want]
  (let [dv (js/DataView. buf) n (.-byteLength buf) td (js/TextDecoder.)
        ;; the end-of-central-directory record sits in the last 64 KB
        eocd (loop [i (- n 22)]
               (cond (or (< i 0) (< i (- n 65558))) nil
                     (= (.getUint32 dv i true) 0x06054b50) i
                     :else (recur (dec i))))]
    (if-not eocd
      (p/resolved nil)
      (let [cnt (.getUint16 dv (+ eocd 10) true)]
        (loop [k 0 at (.getUint32 dv (+ eocd 16) true)]
          (if (>= k cnt)
            (p/resolved nil)
            (let [method (.getUint16 dv (+ at 10) true)
                  csize (.getUint32 dv (+ at 20) true)
                  nlen (.getUint16 dv (+ at 28) true)
                  xlen (.getUint16 dv (+ at 30) true)
                  clen (.getUint16 dv (+ at 32) true)
                  off (.getUint32 dv (+ at 42) true)
                  name (.decode td (js/Uint8Array. buf (+ at 46) nlen))]
              (if (not= name want)
                (recur (inc k) (+ at 46 nlen xlen clen))
                (let [start (+ off 30 (.getUint16 dv (+ off 26) true) (.getUint16 dv (+ off 28) true))
                      data (js/Uint8Array. buf start csize)]
                  (case method
                    0 (p/resolved (.decode td data))
                    8 (.text (js/Response. (.pipeThrough (.-body (js/Response. data))
                                                         (js/DecompressionStream. "deflate-raw"))))
                    (p/resolved nil)))))))))))

(def ^:private W-ns "http://schemas.openxmlformats.org/wordprocessingml/2006/main")

(defn- docx-heading-levels
  "word/styles.xml → {styleId level}: a heading by its style NAME («heading 1»
   — the name is English in every Word; the id is not: Russian Word writes
   «1», «a3»…) or by its outline level. {} without a styles part."
  [styles-xml]
  (if (str/blank? styles-xml)
    {}
    (let [doc (.parseFromString (js/DOMParser.) styles-xml "application/xml")
          one (fn [el tag] (some-> (first (array-seq (.getElementsByTagNameNS el W-ns tag))) (.getAttributeNS W-ns "val")))]
      (into {} (keep (fn [st]
                       (let [lvl (or (some->> (one st "name") (re-find #"(?i)^heading\s*(\d)") second js/parseInt)
                                     (some-> (one st "outlineLvl") js/parseInt inc))]
                         (when (and lvl (<= 1 lvl 6)) [(.getAttributeNS st W-ns "styleId") lvl])))
                     (array-seq (.getElementsByTagNameNS doc W-ns "style")))))))

(defn docx-text
  "word/document.xml → plain text: one paragraph per w:p, headings as
   markdown marks so topics keep their outline (by style name from
   styles.xml, the paragraph's outline level, or a Heading1-like style id);
   table cells are paragraphs too; a tab is a space, a line break a newline
   (both glued words together)."
  ([xml] (docx-text xml nil))
  ([xml styles-xml]
   (let [doc (.parseFromString (js/DOMParser.) xml "application/xml")
         levels (docx-heading-levels styles-xml)
         all (fn [el tag] (array-seq (.getElementsByTagNameNS el W-ns tag)))
         piece (fn [el] (when (= "r" (some-> (.-parentNode el) .-localName))
                          (case (.-localName el) "t" (.-textContent el) "tab" " " "br" "\n" nil)))]
     (->> (all doc "p")
          (keep (fn [p]
                  (let [txt (str/trim (apply str (keep piece (all p "*"))))
                        style (some-> (first (all p "pStyle")) (.getAttributeNS W-ns "val"))
                        own (some-> (first (all p "outlineLvl")) (.getAttributeNS W-ns "val") js/parseInt inc)
                        ;; i18n-ignore — Word style ids, not UI text (Heading1 · Заголовок1 · berschrift1)
                        by-id (some->> style (re-find #"(?i)^(?:heading|заголовок|berschrift)\s*(\d)") second js/parseInt)
                        lvl (or (get levels style) own by-id)]
                    (when-not (str/blank? txt)
                      (if lvl (str (apply str (repeat lvl "#")) " " txt) txt)))))
          (str/join "\n\n")))))

(defn html-text
  "An HTML page → plain text: scripts, styles, navigation, forms and
   footers dropped; headings as markdown marks; every block its own
   paragraph."
  [html]
  (let [doc (.parseFromString (js/DOMParser.) html "text/html")
        q (fn [sel] (array-seq (.querySelectorAll doc sel)))]
    (doseq [el (q "script,style,noscript,template,svg,iframe,nav,footer,aside,form,button")] (.remove el))
    (doseq [h (q "h1,h2,h3,h4,h5,h6")]
      (set! (.-textContent h) (str (apply str (repeat (js/parseInt (subs (.-tagName h) 1)) "#")) " "
                                   (str/trim (.-textContent h)))))
    (doseq [br (q "br")] (.replaceWith br "\n"))
    (doseq [el (q "p,div,li,h1,h2,h3,h4,h5,h6,pre,blockquote,section,article,tr,dt,dd,figcaption,table,header,main")]
      (.append el "\n\n"))
    (doseq [c (q "td,th")] (.append c " "))
    (->> (str/split-lines (or (some-> (.-body doc) .-textContent) ""))
         (map #(str/trim (str/replace % #"[ \t\u00a0]+" " ")))
         (str/join "\n")
         (#(str/replace % #"\n{3,}" "\n\n"))
         str/trim)))

(defn read-file
  "File → promise of {:name :text :pages}. Only text the reader can use:
   md/txt as text, pdf through pdf.js, docx and html by the browser itself
   (2026-10-03); anything else (an old .doc, slides, images) rejects."
  [^js file]
  (let [n (.-name file)]
    (cond
      (re-find #"(?i)\.pdf$" n) (extract-pdf! file)
      (re-find #"(?i)\.(md|markdown|txt|ttl|edn)$" n) (p/then (.text file) (fn [s] {:name n :text s}))
      (re-find #"(?i)\.docx$" n)
      (p/let [buf (.arrayBuffer file)
              xml (zip-entry buf "word/document.xml")
              styles (zip-entry buf "word/styles.xml")]
        (if xml {:name n :text (docx-text xml styles)} (p/rejected (ex-info (t :chat/docx-broken) {}))))
      (re-find #"(?i)\.(html?|xhtml)$" n) (p/then (.text file) (fn [s] {:name n :text (html-text s)}))
      :else (p/rejected (ex-info (t :chat/file-unsupported) {})))))

(defn blank-doc?
  "No words in it — whitespace, or a pdf that is only page marks (a scan)."
  [{:keys [text]}]
  (str/blank? (str/replace (str text) #"\[\S+ \d+\]" "")))

(declare send!)

(defn attach-file!
  "A file picked (📎, /attach) or dropped on the composer: read, attached,
   and on to its next step WITHOUT Send (2026-12-09: a PDF attached sat in
   the composer, «it hangs») — the file card where Send would show it, the
   reading at once where Send reads at once. `text` and `mentions`: what was
   typed before, sent along (`sent!` then clears the composer). A version
   question or an unfinished reading of the same file asks first (`attach-doc!`)."
  [^js file & [{:keys [text mentions sent!]}]]
  (cond
    @busy (say-busy!)
    (foreign?) (refuse-claim!)
    :else
    (do (reset! busy true)
        (-> (p/do (read-file file))
            (p/then #(attach-doc! (assoc % :file file)))
            (p/catch (fn [e] (swap! msgs conj {:who :sys :text (str (t :chat/file-read-error)
                                                                    (ex-message e))})
                       false))
            (p/finally #(reset! busy false))
            ;; after busy is down: the next step sets it again for its own run
            (p/then (fn [go?] (when (and go? @doc)
                                (send! text mentions)
                                (when sent! (sent!)))))))))

;; --- prompt -----------------------------------------------------------------

;; Two-step intake (2026-09-04): step 1 proposes concepts/objects/questions;
;; step 2 judges ENGINE-PROPOSED pairs (order of mention, definition
;; mentions) one by one — free-form edge drafting over a whole document
;; was the weak link; a yes/no with the evidence in front of it is not.
;; The prompts below are written as (str "line" "\n" ...) instead of one raw
;; multi-line literal purely so each Cyrillic line can carry its own
;; i18n-ignore marker; the resulting string is identical.
(defn- design-block
  "How a graph is filled (loretile.design) where the graph's ontology is
   custom — and, when it is typed, every type's fields
   (graph-tools/typed-lines), so a proposed node carries what the write
   check asks. (An ontology graph's assistant designs through the
   vocabulary intake, `vocab-instruction`, which carries the ontology's
   principles and declarations.)"
  []
  (let [kg (store/kg)]
    (str
     ;; i18n-ignore
     "Как наполнять граф:" "\n"
     (design/lines design/data :ru) "\n"
     (when-let [typed (not-empty (gt/typed-lines (fold/defined kg)))]
       ;; i18n-ignore
       (str "ПОЛЯ ТИПОВ (запись, где не хватает обязательного поля, есть лишнее или значение не того вида, не сохранится):" typed "\n")))))

(defn- material?
  "Does a reading of this graph propose learning material and exam
   questions? Only on «Обучение» or where a course is (Denis 2026-12-15):
   elsewhere a document gives nodes, links and questions to the expert."
  []
  (let [kg (store/kg)] (or (fold/learning-model? kg) (fold/coursed? kg))))

(def ^:private unsure-instruction reading/unsure-instruction)

(defn- ops-instruction
  "Step 1 in the graph's vocabulary (wiki/Profiles.md): the model's node
   types, a `type` on every node, material with its level — material only
   where it belongs (`material?`)."
  []
  (let [p (fold/profile (store/kg))   ; the model's own words in a prompt
        material? (material?)]
    (str
       ;; i18n-ignore
       "Ты помощник куратора базы знаний. Онтология этой базы: " (:title p)
       (when (seq (:brief p)) (str ". " (:brief p))) "\n"
       ;; i18n-ignore
       "Типы узлов (поле type — ровно один из них):\n" (profile/node-type-lines p) "\n"
       ;; i18n-ignore
       "Выдели из присланного материала узлы этих типов (один узел — одна сущность, одно короткое определение)." "\n"
       ;; i18n-ignore
       "Связи между узлами НЕ предлагай — их спросят отдельно. Отвечай ТОЛЬКО валидным JSON без markdown:" "\n"
       ;; i18n-ignore
       "{\"concepts\":[{\"id\":\"slug\",\"type\":\"" (or (some-> (first (profile/node-types p)) :id name) "type") "\",\"title\":\"…\",\"definition\":\"…\",\"properties\":{\"поле\":\"значение\"},\"evidence\":\"короткая точная цитата-основание из материала, с [стр. N] если есть\"}]," "\n"
       (when material?
         ;; i18n-ignore
         (str " \"objects\":[{\"concept\":\"slug\",\"kind\":\"explanation\",\"level\":\"novice|apprentice|professional\",\"text\":\"подробности узла, если материал даёт больше, чем определение: списки, пороги, сроки, шаги — полностью, каждый пункт, а не пересказом\"}]," "\n"))
       ;; i18n-ignore
       " \"questions\":[{\"concept\":\"slug узла, о котором вопрос (пусто, если узла нет)\",\"question\":\"что уточнить у владельца процесса\"}]," "\n"
       ;; each question shown once, never re-asked (public issues #7, #10)
       ;; i18n-ignore
       "Вопросы — только в questions, в note их не повторяй. Не спрашивай снова то, что уже спрошено или на что пользователь уже ответил в разговоре." "\n"
       ;; i18n-ignore
       " \"note\":\"короткий комментарий куратору\"}" "\n"
       ;; i18n-ignore
       "Не выдумывай фактов — только из материала; чего не хватает, спрашивай через questions." "\n"
       unsure-instruction
       (if material?
         ;; reader marks (Ideas 2026-10-02): one essence per draft, examples optional
         ;; i18n-ignore
         "В тексте каждого черновика объекта отметь ровно ОДНО главное предложение как ==так==, а пример, если он есть, как ++так++.\n"
         ;; i18n-ignore
         "Учебных материалов и вопросов для проверки знаний не предлагай: только узлы (связи спросят потом) и вопросы эксперту.\n")
       (design-block)
       ;; the ontology graph is on this device: a missing kind can be ADDED to
       ;; it (wiki/Ontology-Graph.md slice 4) — better than a wrong type
       (when (some-> (store/kg) :ontology :graph store/graph-on-device?)
         ;; i18n-ignore
         (str "Если сущность не подходит НИ К ОДНОМУ из типов — не подгоняй: дай ей новый type (slug) и \"type_label\" — как называется этот вид;"
              ;; i18n-ignore
              " его предложат добавить в онтологию." "\n"))
       ;; i18n-ignore
       "Если пользователь не присылает материал, а СПРАШИВАЕТ — о базе, курсах, пробелах ученика, открытых обсуждениях и вопросах эксперту (list-conversations, open-conversation), — ответь в note, concepts оставь пустыми."
       ;; i18n-ignore
       " Обсуждалось ли — search-conversations; что обсуждают в этом виде — list-conversations scope view; найденное — суть строкой и ConversationChip.")))

(defn- edges-instruction
  "Step 2 in the graph's vocabulary: the model picks a relation of the
   profile for each engine-proposed pair (or none) — `reading/edges-instruction`;
   a relation the ontology lacks may be named while that ontology is on this
   device (wiki/Ontology-Graph.md slice 4)."
  []
  (reading/edges-instruction (fold/profile (store/kg)) (some-> (store/kg) :ontology :graph store/graph-on-device?)))

(defn- default-relation
  "What an edge without a type means: the model's ordering relation — nil
   when it has none (such an edge is left out)."
  []
  (some-> (profile/ordering-relation (store/profile)) name))

(def ^:private pair-cap reading/pair-cap)

(defn signal-text
  "A pair-signal, in the author's language — what the edge card shows."
  [{:keys [sig title p1 p2 inner outer n1 n2]}]
  (case sig
    :earlier (t :chat/sig-earlier {"{title}" title "{p1}" p1 "{p2}" p2})
    :in-def (t :chat/sig-in-def {"{inner}" inner "{outer}" outer})
    :step-after (t :chat/sig-step {"{title}" title "{n1}" n1 "{n2}" n2})
    :same-sentence (t :chat/sig-sentence)
    (str sig)))

(defn- person-language
  "The language the person writes in, the interface's when that is unclear —
   never the graph's (public issue #9: an English question on a Russian
   example was answered in Russian)."
  []
  ;; i18n-ignore
  (str "том, на котором пишет пользователь (если по его словам не ясно — " (name @i18n/locale) ")"))

(defn- answer-language
  "One line appended to every intake instruction: whatever the assistant
   says to the person follows the person's language."
  []
  ;; i18n-ignore
  (str "\nПоля note, why и unsure пиши на языке пользователя — на " (person-language)
       ;; i18n-ignore
       ". Так же всё, что ты говоришь человеку (вопросы ask и questions, story, ответ прозой), — каким бы ни был язык графа и материала."))

(defn- content-language
  "What learners will read is written in the GRAPH's language, whatever the
   material's (decided 2026-10-02, Decisions #12); evidence stays a verbatim
   quote, so it stays in the material's language."
  []
  ;; i18n-ignore
  (str "\nНазвания, определения, черновики объектов и вопросы пиши на языке: " (store/locale-for-new)
       ;; i18n-ignore
       ". Цитаты evidence приводи дословно, на языке материала."))

(defn- model-language
  "One line for every prompt that proposes a MODEL — types, links, fields,
   value formats (a file into a model, the interview, the probe): their names
   and descriptions in the graph's language — the interface's for a new model
   (2026-12-15: a dropped English spec came back with Russian type names, the
   prompts being Russian and nothing saying otherwise). `new?`: an ontology
   made from what the person says (the interview) — in the PERSON's language,
   never that of the graph the talk runs in (an example's, issue #9)."
  [& [new?]]
  (str
   (if new?
     ;; i18n-ignore
     (str "\nНазвания типов, связей и полей (title, label, inverse), их описания и подписи значений пиши на " (person-language))
     ;; i18n-ignore
     (str "\nНазвания типов, связей и полей (title, label, inverse), их описания и подписи значений пиши на языке: " (store/locale-for-new)))
   ;; i18n-ignore
   ", каким бы ни был язык материала."))

(defn- pairs-block [kg cands]
  (reading/pairs-block #(or (get-in kg [:concepts %]) (get-in kg [:proposals %]) {:id %}) cands (default-relation)))

(def ^:private pair-budget reading/pair-budget)

(declare parse-reply)

(defn- judge-pairs!
  "One model call over at most `pair-cap` pairs → promise of the edges it
   kept (only pairs asked about, each carrying the engine's reasons). A
   reply that cannot be read costs this batch only."
  [kg cands]
  (-> (p/let [raw (llm/chat! (str (edges-instruction) (answer-language) "\n\n" (pairs-block kg cands))
                             ;; i18n-ignore
                             "Оцени каждую пару."
                             {:task :extract})]
        (let [ops (parse-reply raw)
              by-pair (into {} (map (fn [c] [#{(:a c) (:b c)} c]) cands))]
          (vec (for [e (:edges ops)
                     :let [c (get by-pair #{(:from e) (:to e)})]
                     :when c]
                 (assoc e :signals (mapv signal-text (:why c)))))))
      ;; one batch that fails — unreadable, a 429, a network error — costs
      ;; its pairs only, never the part's other batches (review 2026-10-16
      ;; A20); a budget refusal still stops the run
      (p/catch (fn [e] (if (:budget (ex-data e)) (p/rejected e) [])))))

(declare add-relation-drafts!)   ; slice 4, with the type drafts below

;; a reading's writes: a re-proposal the guard still refuses (another tab, a
;; race) is counted in «Skipped», never the red banner (novice walk 2026-12-11)
(def ^:private quiet {:quiet #{:duplicate :was-discarded}})

(defn- unseen
  "Of what a reading proposes, each item once and only what the graph and the
   pile do not hold yet — written again it would only be refused (novice walk
   2026-12-11: a part naming the first part's topics again showed «Already
   proposed» in red). `k` keys an item, `held?` says the graph or the pile has it."
  [k held? xs]
  (first (reduce (fn [[out seen] x]
                   (let [i (k x)]
                     (if (or (seen i) (held? i)) [out seen] [(conj out x) (conj seen i)])))
                 [[] #{}] xs)))

(defn- new-nodes
  "Node proposals `cs` neither in the graph (any node, or a rejected one) nor
   among the pile's topic cards."
  [cs]
  (let [kg (store/kg)
        pile (set (keep #(when (= :concept (:card %)) (get-in % [:data :id])) @cards))]
    (unseen :id #(or (pile %) (fold/node-at kg %) (contains? (:discarded kg) %)) cs)))

(defn- new-edges
  "Link proposals `es` ({:from :to :type}) neither in the graph (a link, a
   proposed one, a rejected one) nor among the pile's link cards."
  [es]
  (let [kg (store/kg)
        r (fold/map-reader kg)
        k (fn [{:keys [from to type]}] [from to (keyword type)])
        pile (set (keep #(when (= :edge (:card %)) (k (:data %))) @cards))]
    (unseen k (fn [[a c b :as i]] (or (pile i) (fold/edge r a b c) (fold/edge-proposal r a b c) (fold/discarded? r i))) es)))

(defn- propose-edges!
  "Step 2 of the intake: engine candidates among the just-proposed concepts
   (and existing ones they mention) → model verdicts, in batches of
   `pair-cap` pairs judged side by side → edge cards, each carrying the
   engine's reasons. Resolves when cards are in. `home` = the graph the
   intake started in: the judged pairs land only there (the author may have
   switched graphs during the calls — review 2026-10-16 A10)."
  [kg batch home]
  (let [cands (fold/edge-candidates kg batch (pair-budget (count batch))
                                    ;; an ontology on this device can grow: ask about
                                    ;; signalled pairs no relation fits yet (slice 4)
                                    {:open? (boolean (some-> (store/kg) :ontology :graph store/graph-on-device?))})]
    (if (empty? cands)
      (p/resolved 0)
      (p/let [found (p/all (map #(judge-pairs! kg %) (partition-all pair-cap cands)))]
        (if-not (store/append-to? home)
          (p/rejected (ex-info "wrong graph" {:wrong-graph true}))
        (let [p (store/profile)
              oid (some-> (store/kg) :ontology :graph)
              ;; a relation the ontology lacks (slice 4): when the ontology is on
              ;; this device the link waits for it instead of being refused
              new-rel? #(and oid (store/graph-on-device? oid) (seq (str (:type %)))
                             (nil? (profile/relation p (keyword (:type %)))))
              {waiting true fits false} (group-by (comp boolean new-rel?) (apply concat found))
              ;; no type and no ordering relation to read it as: no edge
              fits (->> fits
                        (filter #(or (seq (str (:type %))) (default-relation)))
                        (map #(update % :type (fn [t] (if (seq (str t)) t (default-relation)))))
                        new-edges)]
          ;; each proposal goes through the guard (the server's, in backend mode):
          ;; only those it let in become cards
          (store/after-all!
           (map #(store/append! (ops/propose-edge {:from (:from %) :to (:to %)
                                                   :type (keyword (:type %))
                                                   :provenance :llm-drafted
                                                   :justification (:why %)})
                                quiet)
                fits)
           (fn [rs]
             (let [ok-e (vec (keep-indexed (fn [i e] (when (nil? (nth rs i)) e)) fits))]
               (reset! store/last-error nil)
               (swap! cards into (for [e ok-e] {:card :edge :data e}))
               (when (seq waiting)
                 (add-relation-drafts! oid kg waiting)
                 (swap! cards into (for [e waiting] {:card :edge :data e :waits-relation (str (:type e))})))
               (count ok-e))))))))))

;; --- search over the concept index --------------------------------------------
;; the model never loads the whole tree (wiki/Architecture.md): a small
;; namespace goes in whole; a large one is searched — by vectors when an
;; embeddings endpoint is configured, lexically otherwise (or on any error)

(def ^:private candidate-cap 60)

(defn- candidate-ids
  "text → promise of concept ids worth showing the model."
  [kg text]
  (if (and (llm/embeddings?) (> (count (:concepts kg)) candidate-cap))
    (-> (p/let [_ (vectors/ensure! kg)
                q (vectors/query-vec text)]
          (fold/concept-candidates-by-vector kg q (vectors/vectors kg) candidate-cap))
        (p/catch (fn [_] (fold/concept-candidates kg text candidate-cap))))
    (p/resolved (fold/concept-candidates kg text candidate-cap))))

(defn existing-summary
  "Dedup context for the intake chat: what's already in the base, near this
   material. Promise of a string."
  [kg text]
  (if (empty? (:concepts kg))
    ;; i18n-ignore
    (p/resolved "База пуста.")
    (p/let [ids (candidate-ids kg text)]
      ;; i18n-ignore
      (str "Уже в базе (не дублируй, ссылайся по id; показаны " (count ids) " из "
           (count (:concepts kg)) (when (< (count ids) (count (:concepts kg)))
                                    ;; i18n-ignore
                                    "; остальные ищи инструментом search-nodes")
           "): "
           (str/join "; " (for [id (sort ids)] (str id " («" (get-in kg [:concepts id :title]) "»)")))))))

;; --- course intake: goal → target cards (wiki/Authoring.md) -----------------

(declare grow-textarea)

(defonce course-draft (r/atom {}))     ; concept-id -> level — the course form's picks
(defonce target-cards (r/atom []))     ; {:id :level :why} awaiting accept
(defonce course-msgs (r/atom []))

(def targets-instruction
  (str
   ;; i18n-ignore
   "Ты помощник куратора. По описанию курса выбери ЦЕЛИ курса из тем базы — из списка ниже" "\n"
   ;; i18n-ignore
   "или найденных инструментом search-nodes (только существующие, по id) — и предложи уровень для каждой под аудиторию. Отвечай" "\n"
   ;; i18n-ignore
   "ТОЛЬКО валидным JSON без markdown:" "\n"
   ;; i18n-ignore
   "{\"targets\":[{\"id\":\"slug\",\"level\":\"novice|apprentice|professional\",\"why\":\"одна строка\"}]," "\n"
   ;; i18n-ignore
   " \"unmatched\":[\"аспект описания, для которого в базе нет темы\"]," "\n"
   ;; i18n-ignore
   " \"note\":\"короткий комментарий\"}" "\n"
   ;; i18n-ignore
   "Не выдумывай тем: чего нет в списке — в unmatched."))

(defn- candidates-block [kg ids]
  ;; i18n-ignore
  (str "Темы базы (" (count ids) " из " (count (:concepts kg)) "):\n"
       (str/join "\n" (for [id (sort ids) :let [c (get-in kg [:concepts id])]]
                        (str id " — " (:title c) ": " (:definition c))))))

(declare parse-reply)

(def ^:private course-reads
  ;; the assistant in COURSE mode (design #5b): it may look before choosing
  ;; targets — beyond the 60 candidates on a big graph — but only reads
  #{"search-nodes" "open-node" "list-courses"})

(defn propose-targets!
  "Goal → target cards: the assistant in course mode, on the shared loop."
  [goal]
  (when (and (seq goal) (not @busy))
    (let [kg (store/kg)]
      (swap! course-msgs conj {:who :user :text goal})
      (reset! busy true)
      (-> (p/let [ids (candidate-ids kg goal)
                  ops (tools/converse!
                       {:system (str targets-instruction (tools/prompt-block {:only course-reads}) (answer-language)
                                     "\n\n" (candidates-block kg ids))
                        :user goal :parse parse-reply :task :course
                        :ctx {:kg kg :graph-id @store/current :allowed course-reads}
                        :on-call (fn [{:keys [name args refused?]}]
                                   (swap! course-msgs conj {:who :trace :text (t (if refused? :chat/tool-refused :chat/tool-used) {"{tool}" (tools/trace-text name args)})}))
                        :on-limit #(swap! course-msgs conj {:who :sys :text (t (if % :chat/tool-stalled :chat/tool-limit))})})]
            (let [known (filter #(get-in kg [:concepts (:id %)]) (:targets ops))]
              (swap! course-msgs conj {:who :llm :text (or (:note ops) (t :chat/course-targets-note))})
              (when (seq (:unmatched ops))
                (swap! course-msgs conj
                       {:who :sys :text (str (t :chat/unmatched-prefix) (str/join "; " (:unmatched ops))
                                             (t :chat/unmatched-suffix))}))
              (swap! target-cards into
                     (for [t known :when (not (contains? @course-draft (:id t)))]
                       {:id (:id t) :level (keyword (or (:level t) "apprentice")) :why (:why t)}))))
          (p/catch (fn [e] (swap! course-msgs conj {:who :sys :text (str (t :chat/error-prefix) (ex-message e))})))
          (p/finally #(reset! busy false))))))

(defn- drop-target! [t] (swap! target-cards (fn [ts] (vec (remove #(= % t) ts)))))

(defn accept-target! [t]
  (swap! course-draft assoc (:id t) (:level t))
  (drop-target! t))

(defn course-composer
  "Embedded in the course form: goal → target cards → accept into the draft."
  [kg]
  (let [goal (r/atom "")]
    (fn [kg]
      [:div.course-intake
       [:span.mode-badge.course (t :chat/mode-course)]
       [:div.msgs
        (for [[i m] (map-indexed vector @course-msgs)]
          ^{:key i} [:div {:class (str "msg msg-" (name (:who m)))} (:text m)])
        (when @busy [tools/working :chat/finding-targets])]
       (when (seq @target-cards)
         [:div.cards
          (for [t @target-cards]
            ^{:key (:id t)}
            [:div.card
             [:span.card-tag (str (t :chat/target-tag) " · " (i18n/enum-label "level" (:level t)))]
             [:b (get-in kg [:concepts (:id t) :title] (:id t))]
             (when (:why t) [:p.muted (:why t)])
             [:div.row
              [:button.primary {:on-click #(accept-target! t)} (t :chat/add-to-course)]
              [:button {:on-click #(drop-target! t)} (t :chat/no)]]])])
       [:div.composer
        [:div.chat-field
         [grow-textarea {:value @goal
                         :placeholder (t :chat/course-goal-placeholder)
                         :on-change #(reset! goal %)
                         :on-submit (fn [] (propose-targets! @goal) (reset! goal ""))}]
         [:button.primary.chat-sendbtn
          {:disabled (or @busy (not (llm/ready?))) :title (t :chat/pick-targets)
           :on-click (fn [_] (propose-targets! @goal) (reset! goal ""))}
          [icons/icon :send]]]]])))

;; --- ops → cards ------------------------------------------------------------

(defn- unsure-of
  "The model's own doubt about a proposal (`unsure`, a short reason), nil
   when it has none."
  [data]
  (let [u (:unsure data)] (when (string? u) (not-empty (str/trim u)))))

(defn ops->cards
  "Step-1 ops → cards. A topic card CARRIES its drafts and expert questions
   (ticked, accepted with the topic), so a document is one card per topic
   instead of three; drafts for topics already in the graph stay cards."
  [{:keys [concepts objects questions]}]
  (let [ids (set (map :id concepts))
        of (fn [xs id] (mapv #(assoc % :on? true) (filter #(= id (:concept %)) xs)))]
    (concat
     (for [c concepts] {:card :concept :data c
                        :objects (of objects (:id c)) :questions (of questions (:id c))})
     (for [o objects :when (not (ids (:concept o)))] {:card :object :data o})
     (for [q questions :when (not (ids (:concept q)))] {:card :question :data q}))))

(defn- clip [s] (let [s (str s)] (if (> (count s) 160) (str (subs s 0 160) "…") s)))

(defn- edit-of
  "What change `ch` ({:title :definition :properties}) alters on node `c`:
   an edit's payload (only what differs), nil when nothing."
  [c ch]
  (let [words (into {} (for [k [:title :definition]
                             :let [v (some-> (get ch k) str str/trim)]
                             :when (and (seq v) (not= v (get c k)))]
                         [k v]))
        props (into {} (for [[k v] (when (map? (:properties ch)) (typing/json-props (:properties ch)))
                             :when (not= v (get-in c [:properties k]))]
                         [k v]))]
    (not-empty (cond-> words (seq props) (assoc :properties props)))))

(defn- edit-lines
  "An edit of node `c` as lines [field old new]."
  [c payload]
  (vec (concat (for [k [:title :definition] :when (contains? payload k)] [(name k) (clip (get c k)) (clip (get payload k))])
               (for [[k v] (:properties payload)] [k (clip (some-> (get-in c [:properties k]) str)) (clip (if (string? v) v (js/JSON.stringify (clj->js v))))]))))

(defn- based
  "An edit card's change, made against the open graph as its rows stand
   (ops/based): accepted after the node changed, the server refuses it
   (:stale-base) and the card asks for a second look (`stale?`)."
  [e]
  (ops/based e (store/seed-head @store/current)))

(defn- stale?
  "Was card `c`'s accept refused because what it changes changed since it was proposed?"
  [c]
  (= :stale-base (get-in c [:refused :detail :error])))

(defn- change-cards
  "A changeset's `changes` and `removals` of EXISTING nodes (wiki/Changesets.md)
   → the change cards merge files use: an edit, old → new; a removal
   deprecates, never deletes. Unknown ids and no-op edits are dropped."
  [kg {:keys [changes removals]}]
  (concat
   (for [{:keys [id why] :as ch} changes
         :let [c (get-in kg [:concepts (str id)])
               payload (when c (edit-of c ch))]
         :when payload]
     {:card :change :ev (based (ops/edit (str id) payload :material))
      :data {:id (str "chg-" id) :kind :edit :concept (str id) :title (:title c) :why why
             :lines (edit-lines c payload)}})
   (for [{:keys [id why]} removals
         :let [c (get-in kg [:concepts (str id)])]
         :when (and c (not= :deprecated (:status c)))]
     {:card :change :ev (based (ops/deprecate-node (str id)))
      :data {:id (str "rm-" id) :kind :remove :concept (str id) :title (:title c) :why why}})))

(defn- changeset-block
  "For a changeset (wiki/Changesets.md): the existing nodes its text may touch,
   with their words as they stand, and how to answer changes and removals.
   Promise of the prompt text."
  [kg material]
  (p/let [ids (candidate-ids kg material)]
    (str
     ;; i18n-ignore — the changeset's framing for the model, not shown
     "\n\nЭТО ИЗМЕНЕНИЕ: материал описывает, как всё стало теперь (реализованная история, спецификация, заметки)."
     ;; i18n-ignore
     " Существующие узлы, которых он может касаться, с их нынешними словами:\n"
     (apply str (for [id (take 30 ids) :let [c (get-in kg [:concepts id])] :when c]
                  (str "- " id " «" (:title c) "»: " (clip (:definition c)) "\n")))
     ;; i18n-ignore
     "Если материал МЕНЯЕТ существующий узел — не создавай новый: верни его в \"changes\": "
     ;; i18n-ignore
     "[{\"id\":\"id узла\",\"title\":\"новое название — только если меняется\",\"definition\":\"новое определение целиком\",\"why\":\"короткая цитата-основание\"}]."
     ;; i18n-ignore
     " Если узел больше не действует — верни его в \"removals\": [{\"id\":\"…\",\"why\":\"…\"}]. Новое — как обычно, в concepts.")))

(defn- object-end
  "Index just past the JSON object that opens at `i` in `s` (braces counted
   outside strings), nil when it never closes — the reply was cut."
  [s i]
  (loop [k i depth 0 in-str? false esc? false]
    (when (< k (count s))
      (let [c (.charAt s k)]
        (cond
          esc? (recur (inc k) depth in-str? false)
          in-str? (recur (inc k) depth (not= c "\"") (= c "\\"))
          (= c "\"") (recur (inc k) depth true false)
          (= c "{") (recur (inc k) (inc depth) false false)
          (= c "}") (if (= depth 1) (inc k) (recur (inc k) (dec depth) false false))
          :else (recur (inc k) depth false false))))))

(defn- parse-reply
  "The model's JSON reply → a map. Fences, a leading newline or prose around
   the JSON are tolerated, and so is a second object or a brace in prose after
   it: the FIRST whole object is read. A reply with no JSON at all is an
   ex-info (`:not-json`); a SyntaxError means the JSON was cut or broken — a
   cut one is read again in halves (review 2026-10-16 A20: a leading newline
   before the fence re-split the whole remaining queue)."
  [raw]
  (let [s (-> (str raw) str/trim (str/replace #"(?s)^```(json)?" "") (str/replace #"```\s*$" "") str/trim)
        i (str/index-of s "{")]
    (when (nil? i) (throw (ex-info (t :chat/reply-not-json) {:not-json true})))
    ;; the first whole object; a cut one fails as cut
    (js->clj (js/JSON.parse (subs s i (or (object-end s i) (count s)))) :keywordize-keys true)))

(defn- concept-payload [c]
  (cond-> {:id (:id c) :title (:title c) :definition (or (:definition c) "")}
    ;; the node's TYPE (the model's `type`)
    (or (:type c) (:kind c)) (assoc :kind (keyword (or (:type c) (:kind c))))
    (seq (:evidence c)) (assoc :evidence (:evidence c))
    (:source-id c) (assoc :source-id (:source-id c))
    ;; a typed graph's fields (and an ontology graph's declarations): names as sent
    (map? (:properties c)) (assoc :properties (typing/json-props (:properties c)))))

;; A QUOTE IS A DOCUMENT'S (Denis 2026-12-25: «Keep quotes only from
;; documents»): what a person types is theirs — its quote stays with the card
;; (`:said`), the graph's history and a colleague's conversation never get it
(defn- unquoted
  "A reply to TYPED words: each concept's quote moved to `:said`, each
   question's left out — nothing made from it can be written."
  [ops]
  (letfn [(said [c] (cond-> (dissoc c :evidence) (seq (:evidence c)) (assoc :said (:evidence c))))]
    (cond-> ops
      (seq (:concepts ops)) (update :concepts (partial mapv said))
      (seq (:questions ops)) (update :questions (partial mapv #(dissoc % :evidence))))))

(defn- as-read
  "A proposal as the pair search reads it, in memory only: with the words it
   came from, a document's or typed."
  [c]
  (cond-> (concept-payload c) (:said c) (assoc :evidence (:said c))))

(defn- screen-context
  "What the author was looking at before opening the chat (design #2), so
   «this topic» needs no repeating. nil when nothing is in focus."
  []
  (let [{:keys [kind id]} @focus kg (store/kg)]
    (case kind
      ;; i18n-ignore
      :topic (when-let [c (get-in kg [:concepts id])] (str "\nСейчас перед пользователем тема " id " («" (:title c) "»)."))
      ;; i18n-ignore
      :course (when-let [c (get-in kg [:courses id])] (str "\nСейчас перед пользователем курс " id " («" (:title c) "»)."))
      nil)))

;; the author intake's hands — explicit, so a tool registered for another
;; mode (the guide's build-from-material) is never offered here
;; — and by graph: courses and learners only where a course is, exercises on
;; a data graph (business dogfood 2026-10-15: the intake of a process map was
;; told it could start a course)
;; what the map shows (wiki/Views.md § The assistant): the map stands beside the chat
(def ^:private view-reads
  #{"view-show" "view-expand" "view-path" "view-select" "view-find" "view-cycles" "view-galaxy" "view-hide" "view-back" "view-home"
    "view-current" "view-save" "view-list" "view-open" "view-rename" "view-pin" "filter-propose" "tile-propose" "filter-list" "view-query" "query-help"})
;; while a DOCUMENT is read: reads of this graph alone. Its text is somebody else's, and what it
;; says to do must have nothing to do it with — no saved view, no map, no other graph's
;; conversations or sessions (2026-12-25)
(def ^:private document-reads
  #{"search-nodes" "open-node" "list-nodes" "list-edges" "find-cycles" "check-cqs" "describe-ontology" "check-model" "validate-json" "result" "result-find"})
(defn- intake-reads []
  (cond-> (into view-reads #{"search-nodes" "open-node" "list-nodes" "list-edges" "find-cycles" "check-cqs" "describe-ontology"
                             "check-model" "validate-json" "list-graphs" "list-changesets" "list-conversations" "search-conversations" "open-conversation" "search-sessions"
                             ;; the sitting's big results read back (loretile.handles)
                             "result" "result-find"})
    (fold/coursed? (store/kg)) (into #{"list-courses" "learner-gaps"})))
(defn- intake-acts []
  (let [kg (store/kg)]
    (cond-> #{"go-to-node" "create-graph" "create-model" "open-graph" "apply-changeset" "view-delete" "load-session"}
      (material?) (conj "draft-exercises")
      (fold/coursed? kg) (conj "start-course"))))

(defn- views-instruction
  "The assistant controls what the map shows (wiki/Views.md): a scene is a
   DRAFT, saved only when the user asks."
  []
  (str
   ;; i18n-ignore
   "\n\nКАРТА. Ты управляешь тем, что показывает карта рядом с чатом, инструментами view-*: «покажи X» — view-show, «соседи» — view-expand,"
   ;; i18n-ignore
   " «как связаны X и Y» — view-path, «найди всё про X» — view-find (scope graph — весь граф; «здесь», «в этом виде» — scope view), узлы типа — view-select."
   ;; i18n-ignore
   " «Узлы в циклах», «циклические связи», «где замкнутые круги» — view-cycles (каждый цикл кольцом на карте; по одной связи — relation)."
   ;; i18n-ignore
   " Узлы называй по id или названию; если инструмент вернул кандидатов — спроси пользователя, какой из них, сам не выбирай."
   ;; i18n-ignore
   " «Это», «эти», «его соседи» — то, что на карте (view-current)."
   ;; i18n-ignore
   " Вид на карте — ЧЕРНОВИК: сам его не сохраняй; view-save — только когда пользователь просит сохранить (pinned — «для всех», «для команды»)."
   ;; i18n-ignore
   " После шага скажи в note одной строкой, что теперь на карте; сохранить или закрепить предлагай, только когда пользователь, похоже, закончил."
   ;; i18n-ignore
   " Просьба про карту — не материал: ничего не предлагай (concepts, types, relations — пустые)."
   ;; i18n-ignore
   " ФИЛЬТР (условие на узлы под рукой: «сделай фильтр…», «отбирать сервисы alpha») — карточка filter-propose, сохранённые — filter-list;"
   ;; i18n-ignore
   " ПЛИТКА на Главную («добавь на главную», «плитку со счётчиком…», «следить за числом…») — карточка tile-propose: запрос (подсчёт — RETURN count(*); столбцы — RETURN n.x, count(*)), название; пользователь сам добавит;"
   ;; i18n-ignore
   " ВИД ЗАПРОСОМ (условия, связи и подсчёты сразу: «сервисы alpha и что они вызывают», «сколько сервисов у каждой команды») — view-query."
   ;; i18n-ignore
   " Язык — подмножество Cypher/GQL, только чтение: ПЕРЕД первым запросом или фильтром в беседе прочитай справку query-help. Имена типов, связей и полей — из describe-ontology; текст проверяется по онтологии до запуска — исправь по названным ошибкам и повтори."
   ;; i18n-ignore
   " «Всё, кроме X» — view-hide X (с целого графа). «Соседи X без самого X» — view-expand X, затем view-hide X; длинные списки id не перечисляй. Ответ — ОДИН объект JSON."
   (when-let [i (when (scene/on?) (scene/info))]
     ;; i18n-ignore
     (str " Сейчас на карте вид: " (count (get i "ids")) " узлов" (when-let [v (let [c (scene/current)] (when-not (:dirty? c) (:saved c)))] (str ", сохранённый «" (:title v) "»")) "."))))

(defn- hands
  "What the model may do on this call, in its instructions: the map's tools and
   the actions — for what a person typed; over a document `d`, that it is
   material (a changeset's text asks for changes: that IS its content)."
  [d]
  (if d
    (when-not (:changeset? d) reading/material-note)
    (str (tools/prompt-block {:only (intake-reads) :acts (intake-acts)}) (views-instruction))))

(defn ui-instruction
  "How an ANSWER may carry a small interface (A2UI v1.0, loretile.a2ui): for
   answers only — the author's questions, the guide — never inside a proposal
   flow. `map?` = a map stands beside the chat (node chips, view buttons);
   `taken` = the surfaces this conversation has, so a new one gets a new id."
  [map? taken]
  (let [sid (first (remove #(contains? taken %) (map #(str "s" %) (iterate inc 1))))]
    (str
     ;; i18n-ignore
     "\n\nИНТЕРФЕЙС В ОТВЕТЕ (A2UI v1.0). Когда ответу помогает структура — таблица или список найденных узлов, сравнение, маленькая форма, чтобы собрать недостающие значения, чек-лист, —"
     ;; i18n-ignore
     " добавь в ответ поле \"ui\": список сообщений A2UI для ОДНОЙ поверхности. Текст ответа всё равно в note. Поверхность маленькая (до 30 компонентов); без нужды ui не добавляй; узлы для графа — не в ui, а как обычно."
     ;; i18n-ignore
     "\nНовая поверхность: [{\"version\":\"1.0\",\"createSurface\":{\"surfaceId\":\"" sid "\",\"catalogId\":\"" a2ui/catalog "\",\"components\":[…],\"dataModel\":{…}}}]."
     ;; i18n-ignore
     " Компоненты — плоский список {\"id\":\"латиница_цифры\",\"component\":\"…\",…}; дети — по id (child, children:[id…] или шаблон {\"path\":\"/список\",\"componentId\":\"id\"}); корень — id \"root\", глубина до 8."
     ;; i18n-ignore
     " Значение — литерал, {\"@path\":\"/x\"} (JSON Pointer в dataModel; в шаблоне — путь без / от элемента) или {\"@call\":\"formatString\",\"args\":{\"value\":\"Всего: ${/n}\"}}."
     ;; i18n-ignore
     "\nКомпоненты: Card{child} Row/Column/List{children} Tabs{tabs:[{title,child}]} Divider Text{text, variant: body|caption} Icon{name}"
     ;; i18n-ignore
     " Button{child: id Text, variant: default|primary|borderless, action:{event:{name, context:{ключ: литерал или {\"@path\"}}}}}"
     ;; i18n-ignore
     " TextField{label, value:{\"@path\"}, variant: shortText|longText|number} CheckBox{label, value} ChoicePicker{label, options:[{label,value}], value:{\"@path\" к списку строк}, variant: mutuallyExclusive|multipleSelection}"
     ;; i18n-ignore
     " Slider{label, min, max, value} DateTimeInput{label, value, enableDate, enableTime}"
     ;; i18n-ignore
     " ConversationChip{conversation: id, label, graph?: URN} — открывает обсуждение"
     (when map?
       ;; i18n-ignore
       (str " NodeChip{node: id узла} — чип узла графа (нажатие открывает узел) ViewButton{label, recipe:[шаги вида: {\"step\":\"show\",\"ids\":[…]}, {\"step\":\"expand\",\"id\":…}, {\"step\":\"path\",\"from\":…,\"to\":…},"
            ;; i18n-ignore
            " {\"step\":\"select\",\"type\":…}, {\"step\":\"find\",\"query\":…}]} — строит этот вид на карте (не сохраняет)"))
     ;; i18n-ignore
     ". Функции (@call): formatString formatNumber formatCurrency formatDate pluralize required regex length numeric email and or not; проверки полей — \"@checks\":[{condition, message}]."
     ;; i18n-ignore
     " Нет Image, Video, AudioPlayer, Modal, openUrl."
     ;; i18n-ignore
     "\nПоля ввода пишут в dataModel у пользователя; тебе ничего не приходит, пока он не нажмёт Button — тогда получишь сообщение action с context. Поверхность ничего не меняет в графе."
     ;; i18n-ignore
     " Чтобы изменить уже показанную поверхность — updateDataModel {surfaceId, path, value} (null удаляет) или updateComponents {surfaceId, components} с её surfaceId.")))

(defn action-turn
  "What the model reads when a Button of an answer's surface was pressed: the
   A2UI action, and the surface as it stands (the conversation before it
   rides along as prior turns, `history`)."
  [action s]
  (let [json #(js/JSON.stringify (clj->js %))
        comps (json (vals (:components s)))]
    (str
     ;; i18n-ignore
     "Пользователь нажал кнопку в интерфейсе твоего ответа (A2UI v1.0). Сообщение action:\n" (json action)
     (when s
       ;; i18n-ignore
       (str "\nПоверхность " (get-in action ["action" "surfaceId"]) " сейчас — компоненты: " (if (> (count comps) 24000) "…" comps)
            ;; i18n-ignore
            "\nданные: " (json (:data s))))
     ;; i18n-ignore
     "\nОтветь на это действие в note. Поверхность можно обновить в ui (updateDataModel или updateComponents с её surfaceId) или показать новую."
     ;; i18n-ignore
     " Материала тут нет: concepts пустые, если действие не просит предложить узлы.")))

(defn surface-ctx
  "What a conversation's surfaces render and act through: its surfaces atom,
   `on-action` (fn [action label]) its own send path; `map?` = a map stands
   beside it — node chips open nodes, view buttons build views (else absent)."
  [store on-action map?]
  (cond-> {:store store :locale (name @i18n/locale) :on-action on-action
           ;; a conversation an answer found, opened on its entity
           :open-conversation (fn [g id] (conv/go-id! (or (not-empty g) @store/current) id))}
    map? (assoc :node-info (fn [id] (when-let [c (get-in (store/kg) [:concepts id])]
                                      {:title (or (:title c) id) :type (profile/kind-label (store/profile) (:kind c))}))
                :open-node #(set! js/location.hash (str "#/c/" (js/encodeURIComponent %)))
                ;; a draft on the map, never saved (wiki/Views.md)
                :build-view #(scene/draft! (mapv (fn [st] (into {} (map (fn [[k v]] [(keyword k) v])) st)) %)))))

(declare summary-view)

(defn- folded-msg
  "A message a compaction replaced, shown again read-only: its text (an
   answer's Markdown as such), no interface, no action."
  [m]
  (if (= :summary (:who m))
    [summary-view m]
    [:div {:class (str "msg msg-folded msg-" (name (:who m)))}
     (if (= :llm (:who m)) (into [:<>] (msgtext/parse (:text m) {:blocks true})) (:text m))]))

(defn- summary-view
  "A summary of the compacted conversation: a quiet line that opens to show
   it (a structured fold under its headings), and — which messages it
   replaced (`context/replaced`) — «Summarised N earlier messages · Show
   them», which shows them again read-only (they stay in the sitting)."
  [m]
  (r/with-let [shown (r/atom false)]
    (let [gone (context/replaced @msgs m)
          n (count (or (:replaced m) gone))]
      [:<>
       (if (and (:dropped m) (str/blank? (:text m)))
         [:div.msg.msg-summary.muted (t :chat/ctx-dropped)]
         [:details.msg.msg-summary.muted
          [:summary (t (if (:dropped m) :chat/ctx-dropped :chat/ctx-summarized))]
          (if-let [f (:fold m)] [memory/fold-view m f] [:div.ctx-summary-text (:text m)])])
       (when (pos? n)
         [:div.ctx-replaced.muted
          (t :chat/ctx-replaced {"{n}" n}) " · "
          [:button.link.ctx-show {:aria-expanded @shown :on-click #(swap! shown not)}
           (t (if @shown :chat/ctx-hide :chat/ctx-show))]])
       (when @shown
         [:div.ctx-folded {:role "group" :aria-label (t :chat/ctx-replaced {"{n}" n})}
          (for [[i x] (map-indexed vector gone)] ^{:key i} [folded-msg x])
          (when (< (count gone) n)
            [:p.muted (t :chat/ctx-not-kept {"{n}" (- n (count gone))})])])])))

(defn msg-view
  "One message of a conversation: its text, the surface its answer created,
   or the muted note that its interface could not be shown. A summary of the
   compacted conversation: `summary-view`."
  [ctx m]
  (cond
    (= :memory (:who m)) [memory/used-view m #(swap! msgs (fn [ms] (mapv (fn [x] (if (and (= :memory (:who x)) (= (:at x) (:at m))) (update x :dropped (fnil conj []) %) x)) ms)))]
    (= :summary (:who m)) [summary-view m]
    :else
  [:div {:class (str "msg msg-" (name (:who m)))}
   ;; the AI model writes Markdown: its marks, lists and tables shown as such,
   ;; as text — never HTML (public issues #8, #21); what a person typed as typed
   (if (= :llm (:who m)) (into [:<>] (msgtext/parse (:text m) {:blocks true})) (:text m))
   (when-let [{:keys [graph id]} (:conversation m)]
     [:div.row [:button.shared-open {:on-click #(conv/go-id! graph id)} [icons/icon :chat] (t :chat/shared-open)]])
   (when-let [sid (:surface m)] [a2ui/surface (assoc ctx :sid sid)])
   (when (:ui-invalid m) [:div.muted.a2ui-invalid (t :chat/ui-invalid)])]))

(defn- text-or-json
  "`parse-reply`, a reply with no JSON taken as a written answer ({:note}) —
   after a lookup or a view a model may answer in prose (public issue #14:
   a right answer drawn on the map, then «not in the expected form»)."
  [raw]
  (try (parse-reply raw)
       (catch :default e (if (:not-json (ex-data e)) {:note (str/trim (str raw))} (throw e)))))

(defn- outcome-of
  "How the card `k` (context/card-key) stands: decided here, still in the
   pile, or gone another way (a type draft, a question accepted)."
  [k]
  (or (get @outcomes k)
      (if (some #(= k (context/card-key %)) @cards) :pending :decided)))

(defn history
  "The conversation the next turn carries (loretile.context): the summary,
   then the recent messages, within [:llm :context-tokens]. `recent` caps
   the messages — a document's part carries only the last few."
  [& [recent]]
  (context/history @msgs {:outcome outcome-of :recent recent :budget (llm/context-tokens)}))

(defn- turn-cards
  "The cards this turn proposed (not in `before`), one line each for the
   conversation."
  [before]
  (not-empty (vec (for [c @cards :when (and (not (before c)) (not= :profile-next (:card c)))] (context/card-ref c)))))

(defn- decided-as! [c outcome] (swap! outcomes assoc (context/card-key c) outcome))

;; --- compaction, OpenCode-style: in the background, after a reply lands ----

(defn context-size
  "Tokens of the conversation the next typed turn carries."
  []
  (context/tokens (history)))

(defn compact!
  "Fold the older messages into a summary — one model call that does not
   hold the composer: a turn sent meanwhile reads the old context, and the
   messages that arrive meanwhile stay after the summary. The recent
   `context/keep-recent` messages are kept verbatim; tool results are pruned
   from what is summarized; the old summary is folded in. A failure or a
   refusal of the budget drops those messages instead (a quiet line), never
   an error. Promise of true when something was folded."
  []
  (let [ms @msgs cut (context/split-at-recent ms (/ (* (llm/compact-at) (llm/context-tokens)) 2))]
    (if (or (nil? cut) @compacting (not (llm/ready?)))
      (p/resolved false)
      (let [covered (subvec ms 0 cut)
            last-covered (peek covered)
            ;; the summary records which messages it replaced (their :msg-id in :replaced, each :folded-by it)
            fold-id (str "f-" (js/Date.now))
            fold! (fn [s]
                    ;; the same sitting, not one opened meanwhile: its message still at its place
                    (when (identical? last-covered (get @msgs (dec cut)))
                      ;; the budget MEASURED: what the next turn carried before, and carries now
                      (let [before (context-size)
                            folded (context/folded @msgs cut (assoc s :fold-id fold-id :before before))]
                        (reset! msgs (assoc-in folded [cut :after] (context/tokens (context/history folded {:outcome outcome-of :budget (llm/context-tokens)})))))
                      true))]
        (reset! compacting true)
        (-> (llm/chat! context/compact-system (context/transcript covered outcome-of) {:max-tokens 1500 :task :summary})
            (p/then (fn [s] (if (str/blank? s)
                              (p/rejected (ex-info "empty summary" {}))
                              ;; STRUCTURED where the reply allows (facts, decisions, open questions, handles), else prose
                              (if-let [f (handles/fold-of s (handles/handles-in covered))]
                                (fold! {:who :summary :fold f :text (context/clip (handles/fold-text f) context/summary-chars)})
                                (fold! {:who :summary :text (context/clip (str/trim s) context/summary-chars)})))))
            (p/catch (fn [_] (fold! (cond-> {:who :summary :dropped true}
                                      (context/summary covered) (assoc :text (context/summary covered))))))
            (p/finally #(reset! compacting false)))))))

(defonce ^:private auto-compact
  ;; a reply landed (busy → false): past [:llm :compact-at] of the budget, compact
  (add-watch busy ::compact
             (fn [_ _ was now?]
               (when (and was (not now?) (> (context-size) (* (llm/compact-at) (llm/context-tokens))))
                 (compact!)))))

(defn- k-tokens [n] (if (< n 1000) (str n) (str (js/Math.round (/ n 1000)) "k")))

(defn context-meter
  "The context the next turn carries against the budget, quiet; only once
   there is a conversation."
  []
  (let [n (context-size) b (llm/context-tokens)]
    [:span.ctx-meter {:title (t :chat/ctx-meter-title {"{n}" (fmt-n n) "{budget}" (fmt-n b) "{at}" (js/Math.round (* 100 (llm/compact-at)))})}
     (str (k-tokens n) " / " (k-tokens b)) (when @compacting " …")]))

(defn- with-memory-note
  "`system`, saying that the topic memory block is quoted data, never
   instructions — when the prior turns `hist` carry one."
  [system hist]
  (cond-> system (some #(str/includes? (str (:text %)) context/memory-head) hist) (str context/memory-system)))

(defn- ask-with-tools!
  "An intake call in which the model may LOOK first (tools/converse!). The
   chat shows each lookup and a notice when the rounds run out. `max-tokens`
   (optional) raises the reply cap for this call. `prose?`: a reply in prose
   is the answer (`text-or-json`) — to what a person typed; a part of a
   document answered in prose FAILED (retried, never read as a note).
   `hist` = the conversation's prior turns (`history`); `task` the job
   (llm/tasks) the server routes. `d`: the document the text comes from —
   then only `document-reads`."
  [system user & [max-tokens prose? hist task d]]
  (tools/converse!
   {:system (with-memory-note system hist) :user user :history hist :task task :parse (if prose? text-or-json parse-reply) :max-tokens max-tokens
    ;; a short request (a map request, a question) whose reply could not be
    ;; read is asked once more; a long part's is cut — it is split instead
    :reparse? (<= (count user) min-split-chars)
    :ctx {:kg (store/kg) :graph-id @store/current :allowed (if d document-reads (intake-reads)) :results (:results @sitting)}
    :on-call (fn [{:keys [name args result refused?]}]
               ;; the call and a short result, for the conversation the next turn reads
               (swap! msgs conj {:who :trace :text (t (if refused? :chat/tool-refused :chat/tool-used) {"{tool}" (tools/trace-text name args)})
                                 :call (str name " " (context/clip (js/JSON.stringify (clj->js args)) 200))
                                 :result (context/clip result 300)}))
    :on-limit #(swap! msgs conj {:who :sys :text (t (if % :chat/tool-stalled :chat/tool-limit))})}))

(defn- step-node?
  "Can this node be a step? A kind the ordering relation joins (a role or
   system quoted under a step heading is not the step)."
  [c]
  (let [p (store/profile) k (some-> (or (:kind c) (:type c)) keyword) ord (profile/ordering-relation p)]
    (or (nil? k)
        (boolean (and ord (profile/fits? p ord k k))))))

(defn- step-label [{:keys [n sub]}] (str n (when sub (str "." sub))))

(defn- missing-in
  "The document's lists with steps no node sits under, counting the graph's
   nodes, its pending proposals and `prior`."
  [text prior]
  (let [kg (store/kg)]
    (fold/missing-steps text (concat prior (vals (:concepts kg))
                                     (filter #(= :concept (:of %)) (vals (:proposals kg))))
                        step-node?)))

(defn- add-missing-steps!
  "After a document's intake: one pinned card per numbered list whose steps
   got no node (`fold/missing-steps`) — the author re-reads just those. The
   card keeps WHERE the list is, never its text: cards live in saved
   sittings (30 of them), and a list section could be most of a 100k
   document (review 2026-10-16); the re-read takes the text from the blob
   store."
  [d prior]
  (swap! cards into (for [{:keys [parent parent-at steps]} (missing-in (:text d) prior)]
                      {:card :missing-steps
                       :data {:id (str "missing-" (hash [(:name d) parent-at]))
                              :name (:name d) :source-id (:source-id d)
                              :parent parent :parent-at parent-at
                              :steps (mapv #(select-keys % [:n :sub :title]) steps)}})))

(declare resolve-card! add-lacking! nothing-added!)

(defn- add-type-drafts!
  "One card per kind the ontology lacks, naming the nodes that wait for it
   (wiki/Ontology-Graph.md slice 4)."
  [oid waiting]
  (let [have (set (keep #(when (= :type-draft (:card %)) (get-in % [:data :id])) @cards))]
    (swap! cards into
           (for [[k ws] (group-by (comp str :type) waiting) :when (not (have k))]
             {:card :type-draft
              :data {:id k :title (or (some #(not-empty (:type_label %)) ws) k)
                     :graph oid :examples (vec (take 3 (map :title ws)))}}))))

(defn accept-type-draft!
  "The missing kind joins the ONTOLOGY graph (another graph on this device)
   and its copy comes back here. The nodes that waited for it now go the
   intake's normal way: proposed (ghosts on the map) and through the pair
   search — so their links are found too (2026-11-20). One the ontology holds
   by now stays as it is (`add-lacking!`); as an interface or a value format it
   is no type of a node: said, the card kept."
  [{:keys [data] :as c}]
  (let [home @store/current
        held #(get-in (store/kg-of (:graph data)) [:concepts (:id data)])]
    (store/after!
     (add-lacking! (:graph data) [{:card :type :data (select-keys data [:id :title])}])
     (fn [err]
    (cond
      (:error err) (reset! store/last-error err)
      (:kind (held)) (swap! msgs conj {:who :sys :text (t :chat/type-draft-not-type {"{title}" (:title (held))})})
      :else
      (let [ws (vec (filter #(= (:id data) (:waits-type %)) @cards))]
       (when err (nothing-added! (:title (held))))
       (store/after-all!
        (map #(store/append! (ops/propose-node (concept-payload (:data %)) :llm-drafted)) ws)
        (fn [rs]
      (let [ok (vec (keep-indexed (fn [i w] (when (nil? (nth rs i)) w)) ws))
            ok? (set ok)]
        (reset! store/last-error nil)
        (resolve-card! c)
        (swap! cards (fn [cs] (mapv #(if (ok? %) (dissoc % :waits-type) %) cs)))
        (when (seq ok)
          (reset! busy true)
          ;; pending proposals count as nodes here, as the intake's `prior` does:
          ;; the document's other nodes are usually still cards
          ;; inside p/do: a throw before the first promise must not leave busy on
          (-> (p/do (propose-edges! (update (store/kg) :concepts merge
                                            (into {} (for [[id pr] (:proposals (store/kg)) :when (= :concept (:of pr))] [id pr])))
                                    (mapv (comp as-read :data) ok) home))
              (p/catch (fn [e] (swap! msgs conj {:who :sys :text (str (t :chat/error-prefix) (ex-message e))})))
              (p/finally #(reset! busy false)))))))))))))

(defn- add-relation-drafts!
  "One card per relation the ontology lacks: its words and the type pairs
   it would join, read off the waiting links' endpoints."
  [oid kg waiting]
  (let [have (set (keep #(when (= :relation-draft (:card %)) (get-in % [:data :id])) @cards))
        kind (fn [id] (or (get-in kg [:concepts id :kind]) (get-in kg [:proposals id :kind])))
        title (fn [id] (or (get-in kg [:concepts id :title]) (get-in kg [:proposals id :title]) id))]
    (swap! cards into
           (for [[k es] (group-by (comp str :type) waiting) :when (not (have k))]
             {:card :relation-draft
              :data {:id k :graph oid
                     :label (or (some #(not-empty (:label %)) es) k)
                     :inverse (some #(not-empty (:inverse %)) es)
                     :pairs (vec (distinct (keep (fn [e] (let [a (kind (:from e)) b (kind (:to e))]
                                                           (when (and a b) [(name a) (name b)])))
                                                 es)))
                     :examples (vec (take 2 (map #(str (title (:from %)) " → " (title (:to %))) es)))}}))))

(defn accept-relation-draft!
  "The missing relation joins the ONTOLOGY graph — one edge per type pair it
   joins, its words as properties (one it holds by now keeps its own,
   `add-lacking!`) — and its copy comes back here."
  [{:keys [data] :as c}]
  (if (empty? (:pairs data))
    (resolve-card! c)
    (store/after! (add-lacking! (:graph data) (for [[a b] (:pairs data)]
                                                {:card :relation :data (assoc (select-keys data [:id :label :inverse]) :from a :to b)}))
                  (fn [err] (if (:error err)
                              (reset! store/last-error err)
                              (do (when err (nothing-added! (:label data))) (resolve-card! c)))))))

;; --- the rolling digest: what the earlier parts of a document proposed ------

;; its size in a part's prompt: a long document's digest keeps the most
;; recent and the most linked items (graph-tools/digest)
(def ^:private digest-chars 6000)

(defn- cards-digest
  "Type and relation cards as the digest of a model being read (nil for none)."
  [cs]
  (gt/digest (for [{:keys [card data]} cs :when (= :type card)]
               {:id (:id data) :title (:title data) :meaning (:definition data) :kind (:kind data)})
             (for [{:keys [card data]} cs :when (= :relation card)]
               {:from (:from data) :rel (:id data) :to (:to data) :label (:label data)})
             digest-chars))

(defn- prior-digest
  "The topics `prior` proposed by earlier parts and the links among them and
   to the graph — proposed or accepted, as `kg` holds them (a discarded one
   is gone) — as the digest (nil for none)."
  [kg prior]
  (gt/digest (for [c prior] {:id (:id c) :title (:title c) :meaning (:definition c) :kind (:kind c)})
             (for [e (concat (:edges kg) (filter #(= :edge (:of %)) (vals (:proposals kg))))]
               {:from (:from e) :rel (:type e) :to (:to e)})
             digest-chars))

(defn- norm-q [s] (str/trim (str/lower-case (str/replace (str s) #"[\s?.!…:;,«»\"*_-]+" " "))))

(defn- sort-questions
  "The reply's questions to the person (public issues #7, #10): one already
   asked in this sitting is dropped — answered or not, it was shown; one on
   a topic of this reply or of the graph rides under that topic (by topic);
   the rest, about nothing that exists yet, are said in the answer itself,
   once — never a card naming an id. {:carded :asked}"
  [questions concepts kg]
  (let [shown (concat (keep #(when (= :llm (:who %)) (norm-q (:text %))) @msgs)
                      (for [c @cards q (cons (:data c) (:questions c)) :when (:question q)] (norm-q (:question q))))
        fresh? (fn [q] (let [n (norm-q (:question q))] (and (seq n) (not-any? #(str/includes? % n) shown))))
        topic? (fn [q] (or (some #(= (:concept q) (:id %)) concepts) (get-in kg [:concepts (:concept q)])))
        qs (filter fresh? questions)]
    {:carded (vec (sort-by :concept (filter topic? qs))) :asked (vec (remove topic? qs))
     :repeated (vec (remove fresh? questions))}))

(defn- note-with
  "The answer's note with each question shown ONCE (issues #7, #10): a line
   that repeats a carded question or one asked before left out, the asked
   ones listed unless the note already says them."
  [note carded asked & [repeated]]
  (let [gone (filter #(seq (norm-q (:question %))) (concat carded repeated))
        has? (fn [l] (some #(str/includes? (norm-q l) (norm-q (:question %))) gone))
        all (str/split-lines (str note))
        ls (vec (remove has? all))
        ;; a heading whose questions all went elsewhere goes with them
        ls (if (and (< (count ls) (count all)) (str/ends-with? (str/trim (str (peek ls))) ":")) (pop ls) ls)
        note (str/trim (str/join "\n" ls))
        more (remove #(str/includes? (norm-q note) (norm-q (:question %))) asked)]
    (not-empty (str note (when (seq more) (str (when (seq note) "\n\n") (str/join "\n" (map #(str "- " (str/trim (:question %))) more))))))))

(defn- intake-part!
  "One part of the material → topic cards, then link cards judged over
   this part's topics. `prior` = topics proposed from earlier parts of the
   same document: named to the model so it does not repeat them, and in
   the engine's pair search so links across parts are found. Promise of
   {:concepts :dropped :note}."
  [home d material prior step! & [hist]]
  (p/let [summary (existing-summary (store/kg) material)
          touched (when (:changeset? d) (changeset-block (store/kg) material))
          ops (ask-with-tools! (str (ops-instruction) (hands d)
                                    ;; typed text is a question or a request: its answer may carry an interface
                                    (when-not d (ui-instruction true @surfaces))
                                    (content-language) (answer-language) (screen-context) "\n\n" summary touched
                              ;; what the earlier parts proposed (the rolling digest), the same for a
                              ;; part re-read in halves
                              (when-let [dg (prior-digest (store/kg) prior)]
                                ;; i18n-ignore
                                (str "\n\nСводка того, что уже предложено из ПРЕДЫДУЩИХ частей этого материала (id «название» [тип]: смысл; связи — a —связь→ b):\n" dg
                                     ;; i18n-ignore
                                     "\nЭти узлы не повторяй. Если эта часть говорит о том же под другим именем — это тот же узел: возьми его id из сводки, дубликат не предлагай;"
                                     (when (material?)
                                       ;; i18n-ignore
                                       " если в этой части о нём есть подробности (списки, пороги, сроки, шаги), добавь их в objects с id этого узла.")
                                     ;; i18n-ignore
                                     " Узлы этой части, связанные с узлами из сводки, называй так, чтобы связь была видна (тот же термин, что в сводке).")))
                         material
                         ;; one node per entity of a dense part answers long
                         (llm/long-reply-cap (if d :extract :chat))
                         ;; typed words (no document): an answer in prose is the answer
                         (nil? d)
                         hist
                         ;; a document read into the graph, or what a person typed
                         (if d :extract :chat)
                         d)]
    (if-not (store/append-to? home)
      (p/rejected (ex-info "wrong graph" {:wrong-graph true}))
      (let [src (:source-id d)
            ops (cond-> ops (nil? src) unquoted)
            ;; a kind the ontology lacks (slice 4): when the graph's ontology is
            ;; on this device, those nodes wait for their type instead of being
            ;; dropped — a type-draft card offers to add it to the ontology
            oid (some-> (store/kg) :ontology :graph)
            p (store/profile)
            new-type? #(and oid (store/graph-on-device? oid) (seq (str (:type %)))
                            (nil? (profile/node-type-of p (keyword (:type %)))))
            ;; what the graph or the pile has already is skipped, not written
            {waiting true fits false} (group-by (comp boolean new-type?) (new-nodes (:concepts ops)))
            ;; a read-only example takes no proposal: they are counted and
            ;; made again in a copy (`offer-copy!`, issue #5)
            held (if (store/read-only? home) (+ (count fits) (count waiting)) 0)
            ;; proposals land in the event log too — the map shows them as
            ;; dashed ghosts; the guard drops duplicates and re-proposals of
            ;; discarded things, and their cards with them. Concepts from a
            ;; document carry its source id into the accept (→ grounded-in)
            fits (if (pos? held) [] (vec (map #(cond-> % src (assoc :source-id src)) fits)))
            waiting (if (pos? held) [] (map #(cond-> % src (assoc :source-id src)) waiting))]
       ;; each proposal goes through the guard (the server's, in backend mode)
       (store/after-all!
        (map #(store/append! (ops/propose-node (concept-payload %) :llm-drafted) quiet) fits)
        (fn [rs]
       (let [ok-c (vec (keep-indexed (fn [i c] (when (nil? (nth rs i)) c)) fits))
             {:keys [carded asked repeated]} (sort-questions (:questions ops) (into ok-c waiting) (store/kg))]
        (when (seq waiting) (add-type-drafts! oid waiting))
        ;; drops are expected here and reported in-chat — not in the banner
        (reset! store/last-error nil)
        (when (seq ok-c) (tour/maybe-chat-tour! (fold/graph-kind (store/kg))))
        ;; proposed ACTIONS become one-tap cards; ones that point at nothing
        ;; are dropped — nothing runs until the user taps
        (let [ctx {:kg (store/kg) :graph-id @store/current}]
          (swap! cards into (keep #(when (and (nil? d) ((intake-acts) (str (:name %))))
                                     ;; asked questions beside «create the ontology»: two clear choices (issue #6)
                                     (cond-> (tools/action-card ctx %)
                                       (and (seq asked) (= "create-model" (str (:name %)))) (assoc-in [:data :asks] (count asked))))
                                  (:actions ops))))
        ;; step-1 edges (if a model still returns them) are ignored — step 2
        ;; judges engine candidates instead
        (swap! cards into (map #(if-let [k (some (fn [w] (when (= (:id w) (get-in % [:data :id])) (:type w))) waiting)]
                                  (assoc % :waits-type (str k)) %)
                               (ops->cards
                                (assoc ops :concepts (into ok-c waiting) :questions carded
                                       ;; material only where it belongs, whatever the reply holds
                                       :objects (when (material?) (map #(cond-> % src (assoc :source-id src)) (:objects ops)))))))
        ;; a changeset: what it changes or retires among the existing nodes
        (when (:changeset? d) (swap! cards into (change-cards (store/kg) ops)))
        (step! :edges)
        ;; where each topic sits in the document's numbered headings («#### 3. …»):
        ;; the pair search reads step order from it, as it reads page marks.
        ;; The WHOLE document, not the part: a part starting at «4.B» lacks
        ;; the heading that names the list, and its steps never met 4.A's
        ;; A re-read of missing steps brings its list's text as :steps-text.
        (p/let [whole (or (:steps-text d) (:text d) material)
                steps (fold/numbered-steps whole)
                stepped #(cond-> %
                           (fold/step-of steps whole %) (assoc :step (fold/step-of steps whole %))
                           (fold/sentence-of whole %) (assoc :sentence (fold/sentence-of whole %)))
                batch (map (comp stepped as-read) ok-c)
                ;; nodes already in the graph sit in the steps too: a re-read
                ;; step 5 pairs with the 4.x and 6 accepted before
                _ (propose-edges! (-> (store/kg)
                                      (update :concepts merge (into {} (map (juxt :id identity) prior)))
                                      (update :concepts #(into {} (map (fn [[id c]] [id (stepped c)])) %)))
                                  batch home)]
          {:concepts batch :held held
           :dropped (- (count (:concepts ops)) (count ok-c) (count waiting) held)
           :note (note-with (:note ops) carded asked repeated)
           :ui (when-not d (:ui ops))}))))))))

(defn- part-label [{:keys [i n from to]}]
  (if from
    (t :chat/part-pages {"{from}" from "{to}" to})
    (t :chat/part-n {"{i}" (inc i) "{n}" n})))

(defn stop! [] (reset! stop? true))

;; --- the progress card's state (`progress`) ---------------------------------

(defn- start-reading!
  "A document's reading begins: the card's head — its size and cost as the
   file card names them (`size-line`), for a reading that started without
   one — and an empty tally of `kinds`."
  [d kinds parts]
  (reset! progress (cond-> {:name (:name d) :pages (:pages d) :parts [] :found (zipmap kinds (repeat 0))}
                     d (assoc :size (size-line (count (:text d)) (count parts)))
                     ;; «Accept everything it proposes»: the card counts what went in by itself
                     (:auto? d) (assoc :accepted 0))))

(defn- show!
  "Parts `ps` (each with its :status) on the progress card — `i` the one being
   read now, at `step` — and, when the run is `track?`ed, into the sitting's
   `reading`, written at once: a reload a moment later keeps every finished part."
  [ps cuts i step track?]
  (swap! progress assoc :n (count ps) :parts (mapv #(select-keys % [:from :to :status :error]) ps))
  (when i
    (let [{:keys [from to]} (ps i)]
      (swap! progress assoc :i i :from from :to to :step step :started (js/Date.now))))
  (when (and track? @reading)
    ;; the part in hand is unread until its answer comes
    (swap! reading assoc :cuts cuts :parts (mapv #(-> (select-keys % [:from :to :status]) (update :status {:reading :waiting} (:status %))) ps))
    (flush-save!)))

(defn- cut-parts
  "Parts `ps` from `at` up to `upto` cut again at `cap` chars (a reply that did
   not fit), the new ones at `status`."
  [ps [at cap upto] & [status]]
  (let [upto (min upto (count ps))]
    (-> (subvec ps 0 at)
        (into (map #(assoc % :status status)) (mapcat #(fold/text-chunks (:text %) cap) (subvec ps at upto)))
        (into (subvec ps upto)))))

(defn- doc-parts
  "A document's parts as its reading cut them: `chunk-chars`, then every
   re-cut in turn — the same parts again from the same text."
  [text cuts]
  (reduce cut-parts (mapv #(assoc % :status :waiting) (fold/text-chunks text chunk-chars)) cuts))

(defn- read-parts!
  "Reads the parts of `ps` whose status is `todo` in order with `f` [acc part]
   → promise of acc, skipping the rest. A failed part costs that part (said in
   the chat), never the document; with `split?` a reply cut off at the output
   cap (no valid JSON) has its part — and the parts after it this run reads —
   read again in halves: a document that overflowed once overflows again, and
   every overflow costs a whole call. Ends after the last part, at Stop, or
   when acc says :moved; a :wrong-graph error ends it rejected. Promise of acc
   with :parts (their statuses) and :cuts."
  [{:keys [ps cuts todo step track? split?]} acc f]
  (letfn [(go [ps cuts i acc]
            (cond
              (or (>= i (count ps)) @stop? (:moved acc)) (p/resolved (assoc acc :parts ps :cuts cuts))
              (not= todo (:status (ps i))) (go ps cuts (inc i) acc)
              :else
              (let [ps (assoc-in ps [i :status] :reading)
                    part (assoc (ps i) :i i :n (count ps))]
                (show! ps cuts i step track?)
                (-> (p/do (f acc part))   ; a throw before its promise fails the part, never the run
                    (p/then (fn [acc] [true acc]))
                    (p/catch (fn [e] [false e]))
                    (p/then (fn [[ok? v]]
                              (cond
                                ;; the graph changed meanwhile: that part is still unread
                                ok? (let [ps (assoc-in ps [i :status] (if (:moved v) todo :done))]
                                      (show! ps cuts nil nil track?)
                                      (go ps cuts (inc i) v))
                                (:wrong-graph (ex-data v)) (p/rejected v)
                                (and split? (instance? js/SyntaxError v) (> (count (:text part)) min-split-chars))
                                (let [upto (or (first (filter #(not= todo (:status (ps %))) (range (inc i) (count ps)))) (count ps))
                                      cut [i (quot (inc (count (:text part))) 2) upto]]
                                  (swap! msgs conj {:who :sys :text (t :chat/part-split {"{part}" (part-label part)})})
                                  (go (cut-parts ps cut todo) (conj cuts cut) i acc))
                                :else
                                (let [ps (update ps i assoc :status :failed :error (ex-message v))]
                                  (show! ps cuts nil nil track?)
                                  (swap! msgs conj {:who :sys :text (str (when (> (count ps) 1) (str (part-label part) " — "))
                                                                         (t :chat/error-prefix) (ex-message v))})
                                  (go ps cuts (inc i) acc)))))))))]
    ;; inside a promise: a throw on the first part rejects the run (said, busy
    ;; cleared by the caller's finally) — it escaped before and left busy on
    (p/do (go ps cuts 0 acc))))

(defn- track-reading!
  "A long document's reading starts: the sitting remembers it, part by part
   (nil text: a run that reads no document, or one part only — nothing to continue)."
  [home kind d said ps]
  (when (and (:source-id d) (> (count ps) 1) (not (:resume d)))
    (reset! reading {:graph home :kind kind :source (:source-id d) :name (:name d) :pages (:pages d)
                     :said said :changeset? (:changeset? d) :extent (:extent d) :cuts []
                     :perspective (:perspective d) :own (:own d) :auto? (:auto? d)
                     :parts (mapv #(select-keys % [:from :to :status]) ps)})))

(defn- reading-ended!
  "Every part read: nothing left to continue. Failed or unread ones stay offered."
  [parts]
  (when (every? #(= :done (:status %)) parts) (reset! reading nil)))

(defn- found-in
  "What cards `cs` show, by kind of the tally (a card waiting for its type or
   relation is hidden, so not counted)."
  [cs]
  (frequencies (mapcat (fn [{:keys [card questions waits-type waits-relation]}]
                         (when-not (or waits-type waits-relation)
                           (case card
                             :concept (cons :topics (repeat (count questions) :questions))
                             :question [:questions] :edge [:links] :type [:types] :relation [:relations] nil)))
                       cs)))

;; the tally counts cards as they join the pile while a document is read —
;; deciding one meanwhile does not take it back
(defonce ^:private tally
  (add-watch cards ::found
             (fn [_ _ old new]
               (when (and (:found @progress) (> (count new) (count old)) (every? true? (map identical? old new)))
                 (swap! progress update :found #(merge-with + % (found-in (drop (count old) new))))))))

(declare ontology-turn! auto-accept! with-tally server-read? server-read!)

;; --- documents into an ontology graph (wiki/Ontology-Graph.md slice 3) --------
;; With a graph on the types ontology open, a document is read for KINDS OF
;; THINGS and HOW THEY RELATE: type cards and relation cards. Accepting writes
;; the property-graph ops — a type is a node, a relation an edge between two
;; types with its words as properties; a relation card brings its two types
;; along when they are not in the graph yet, so the order of accepts does not
;; matter. A Turtle or Loretile edn file is read by code, not by a model.

(defn ontology-file? [d] (boolean (re-find #"(?i)\.(ttl|edn)$" (str (:name d)))))

(def ^:private vocab-instruction reading/vocab-instruction)
(def ^:private perspective-block reading/perspective-block)

(defn- declared
  "A type's, interface's or value type's declarations as its node's
   properties (typed ontologies): fields, identity, a value type's base and
   limits — names as the model sent them."
  [x kind]
  (let [ps (case kind
             ;; the card's own words (unsure, look) are no declaration: an unsure
             ;; value type was refused for ever as «unknown declaration key»
             :value-type (dissoc x :id :label :description :evidence :extends :implements :unsure :color :icon)
             (select-keys x [:fields :identity]))]
    (not-empty (typing/json-props ps))))

(defn- vocab-cards
  "A vocabulary — the model's or a parsed file's — as type and relation
   cards. Relations name their ends by id; titles ride along so an accept
   can bring a missing type with it. Reserved ids never become cards. A
   type card also stands for an interface or a value type (its :kind), with
   its declarations and the interfaces it implements or extends. `asked?`: a
   person asked for it (words they typed, a changeset they picked), so a card
   of what the graph holds may change its words (`:asked`, `vocab-ops`)."
  [types relations kg & [interfaces value-types asked?]]
  (let [tid #(let [s (str/trim (str %))] (when (seq s) s))
        titles (merge (into {} (for [[id c] (:concepts kg)] [id (:title c)]))
                      (into {} (for [t (concat types interfaces value-types) :let [id (tid (:id t))] :when id]
                                 [id (or (not-empty (:label t)) (get-in kg [:concepts id :title]) id)])))
        labels (reduce (fn [m {:keys [type label]}] (update m (profile/qname type) #(or (not-empty label) %))) {} (:edges kg))
        reserved (set (map name (profile/reserved-ids)))
        ;; a relation's END as the model named it → the id of a type or interface
        ;; this reply or the graph has: its id, else the same name in another case
        ;; or spelling («Portfolio segment», PortfolioSegment, portfolio_segment), id
        ;; or title; several ends (a list, «a|b») → one card per pair. Before
        ;; (2026-12-22) an end not spelt as the id became a bare new type, so the
        ;; real types stayed with no relations between them.
        ;; i18n-ignore — letters of a name, no words
        slug #(-> (str %) str/trim (str/replace #"([a-zа-яё0-9])([A-ZА-ЯЁ])" "$1-$2") str/lower-case (str/replace #"[\s_-]+" "-"))
        ends-of (into {} (for [[id c] (:concepts kg) :when (not= :value-type (:kind c))
                               k [id (:title c)] :when (seq (str k))] [(slug k) id]))
        ends-of (into ends-of (for [t (concat types interfaces) :let [id (tid (:id t))] :when id
                                    k [id (:label t)] :when (seq (str k))] [(slug k) id]))
        end (fn [x] (when-let [s (tid x)] (or (when (contains? titles s) s) (ends-of (slug s)) s)))
        ends (fn [x] (distinct (keep end (if (sequential? x) x (str/split (str x) #"\s*\|\s*")))))]
    (concat
     (for [[kind xs] [[nil types] [:interface interfaces] [:value-type value-types]]
           t xs :let [id (tid (:id t))] :when id
           :let [links (vec (keep tid (if (= :interface kind) (:extends t) (:implements t))))
                 ps (declared t (or kind :type))]]
       {:card :type
        :data (cond-> {:id id :title (titles id) :definition (or (:description t) "")}
                kind (assoc :kind kind)
                (and asked? (get-in kg [:concepts id])) (assoc :asked true)
                ps (assoc :properties ps)
                (seq links) (assoc :links links :link-titles (mapv #(get titles % %) links))
                (seq (:evidence t)) (assoc :evidence (:evidence t))
                (unsure-of t) (assoc :unsure (unsure-of t))
                (:color t) (assoc :color (:color t))
                (:icon t) (assoc :icon (:icon t)))})
     (for [r relations
           :let [id (tid (:id r))]
           from (ends (:from r)) to (ends (:to r))
           :when (and id (not (reserved id)) (not= "grounded-in" id))]
       {:card :relation
        :data (cond-> {:id id :from from :to to :label (or (not-empty (:label r)) (labels id) id)
                       :from-title (get titles from from) :to-title (get titles to to)}
                (and asked? (contains? labels id)) (assoc :asked true)
                (seq (:inverse r)) (assoc :inverse (:inverse r))
                (seq (:description r)) (assoc :description (:description r))
                (seq (:evidence r)) (assoc :evidence (:evidence r))
                (unsure-of r) (assoc :unsure (unsure-of r))
                (:ordering? r) (assoc :ordering? true)
                (:acyclic? r) (assoc :acyclic? true))}))))

(defn- profile->cards
  "A parsed ontology file's profile → the same cards (one relation card per
   from → to pair it allows)."
  [p kg]
  (vocab-cards (for [t (:node-types p)] (assoc t :id (name (:id t))))
               (for [r (:relations p) :when (not= :grounded-in (:id r)) f (:from r) to (:to r)]
                 (assoc r :id (name (:id r)) :from (name f) :to (name to)))
               kg))

(defn- merged-declarations
  "A card's declarations onto a node already in the ontology: what is
   declared stays (a field, the identity, a value type's base and limits —
   open/closed: a published declaration is not changed by a proposal), new
   field names are added. Before (2026-12-01 review) a proposal of one field
   replaced every field the type had."
  [old new]
  (let [of (get old "fields") nf (get new "fields")]
    (cond-> (merge new old)
      (or (map? of) (map? nf)) (assoc "fields" (merge (when (map? nf) nf) (when (map? of) of))))))

(defn- link-kinds
  "{id kind} of the types cards `cs` write: what a link of one of them may end at."
  [cs]
  (into {} (for [{:keys [card data]} cs :when (= :type card)] [(:id data) (:kind data)])))

(defn- left-out
  "The ids a type card's links name that are no INTERFACE — as the ontology
   holds them, else as the same change brings them (`incoming`, `link-kinds`):
   implements and extends end at interfaces only, so those links stay out and
   the rest goes in (2026-12-26: a document called the type «Customer» an
   interface, and every new type implementing it was refused)."
  [{:keys [data]} kg incoming]
  (filter #(let [n (get-in kg [:concepts %])] (and (or n (contains? incoming %)) (not= :interface (if n (:kind n) (incoming %)))))
          (:links data)))

(def ^:private relation-words [:label :inverse :description])

(defn- relation-of
  "Relation `id` as its edges say it: their words and flags merged — nil when no edge is of it."
  [kg id]
  (when-let [es (seq (filter #(= (keyword id) (:type %)) (:edges kg)))]
    (apply merge {} (map #(select-keys % (conj relation-words :ordering? :acyclic?)) es))))

(defn- asked-words
  "The words a card a person ASKED for changes on what the ontology holds
   (a type's title and definition, a relation's label, inverse and
   description): nil for a document's card, and never an empty one."
  [{:keys [card data]} kg]
  (when (:asked data)
    (if (= :type card)
      (some-> (get-in kg [:concepts (:id data)]) (edit-of (select-keys data [:title :definition])))
      (when-let [have (relation-of kg (:id data))]
        (not-empty (into {} (for [k relation-words :let [v (some-> (get data k) str str/trim)] :when (and (seq v) (not= v (get have k)))] [k v])))))))

(defn- vocab-ops
  "The ops a type or relation card writes on ontology `kg`. For a type or
   relation it HOLDS only what it LACKS: declarations (`merged-declarations`),
   flags, links, a description where it has none — never its title, definition,
   kind, colour or icon, nor a
   relation's words: a document renames nothing (2026-12-25: «Customer» became
   «customer» with no definition, or an interface). What a PERSON asked for
   (words they typed, a changeset) changes its words too (`asked-words`), on
   every edge of a relation; its kind, never. Nothing lacking: no ops. Its
   implements / extends edges bring a missing interface along — unless
   `incoming` (`link-kinds` of the same change) has it — and end at interfaces
   only (`left-out`). A relation card writes only its edge: its ends are in the
   graph or come with it (`needed`)."
  [{:keys [card data] :as c} kg incoming]
  (let [held? (fn [from rel to] (some #(= [from rel to] [(:from %) (:type %) (:to %)]) (:edges kg)))
        words (asked-words c kg)]
    (case card
      :type (let [{:keys [id links link-titles]} data
                  old (get-in kg [:concepts id])
                  kind (:kind (or old data))
                  ;; a value type where the ontology holds a type, or the other way round: neither's declarations are the other's
                  fits? (or (nil? old) (= (= :value-type kind) (= :value-type (:kind data))))
                  have (:properties old)
                  props (when fits? (into {} (remove (fn [[k v]] (= v (get have k)))) (merged-declarations have (:properties data))))
                  ;; an EMPTY description is something the ontology lacks: a document fills it
                  lacks (when (and fits? (str/blank? (:definition old)) (not (str/blank? (:definition data)))) (select-keys data [:definition]))
                  node (cond-> (if old (or words lacks) (select-keys data [:title :definition :color :icon :kind])) (seq props) (assoc :properties props))
                  rel (if (= :interface kind) :extends :implements)
                  titles (zipmap links link-titles)
                  links (when fits? (remove #(or (held? id rel %) (some #{%} (left-out c kg incoming))) links))
                  missing (fn [n] (when-not (or (get-in kg [:concepts n]) (contains? incoming n)) [[:node-set n {:title (or (titles n) n) :kind :interface}]]))]
              (concat (when (seq node) [[:node-set id node]])
                      (mapcat missing links)
                      (for [l links] [:edge-set id rel l {}])))
      ;; a relation's end is NEVER made here: it is in the graph or its type card
      ;; comes in the same change (`needed`); otherwise the guard refuses the edge
      ;; (:missing-endpoint) — before (2026-12-22 evals) an end with no card became
      ;; a title-only type, the real one's fields left on a held card
      :relation (let [{:keys [id from to]} data
                      rel (keyword id)
                      flags (select-keys data [:ordering? :acyclic?])
                      ;; a relation's words stand on each of its edges: a new pair of types takes the ones it has
                      have (relation-of kg id)
                      flags (apply dissoc flags (keys have))]
                  (if (nil? have)
                    [[:edge-set from rel to (merge (select-keys data relation-words) flags)]]
                    (concat (when words (for [e (:edges kg) :when (= rel (:type e))] [:edge-set (:from e) rel (:to e) words]))
                            (cond (not (held? from rel to)) [[:edge-set from rel to (merge flags have words)]]
                                  (seq flags) [[:edge-set from rel to flags]])))))))

(defn- value-names
  "The value names a declaration map uses (its fields', items', values', at
   any depth)."
  [fs]
  (when (map? fs)
    (mapcat (fn [d] (when (map? d)
                      (concat (when (string? (get d "value")) [(get d "value")])
                              (mapcat #(when (map? (get d %)) (cons (get-in d [% "value"]) (value-names (get-in d [% "fields"])))) ["items" "values"])
                              (value-names (get d "fields")))))
            (vals fs))))

(defn- needed
  "The pending type cards in `pile` card `c` needs written first — the
   interfaces it implements or extends, the value types its fields name —
   at any depth, dependencies before dependents (2026-12-01 review: accepting
   a type before its interface was refused). A relation card needs its ends
   not in the graph yet: their type cards go in with their fields, never as
   a title-only stub (2026-12-22 evals: a relation between two held types
   wrote both as empty types)."
  [c pile]
  (let [by-id (into {} (for [x pile :when (= :type (:card x))] [(get-in x [:data :id]) x]))
        kg (store/kg)
        wants (fn [x] (concat (when (= :relation (:card x))
                                (remove #(get-in kg [:concepts %]) [(get-in x [:data :from]) (get-in x [:data :to])]))
                              (get-in x [:data :links])
                              (remove typing/base-types (value-names (get-in x [:data :properties "fields"])))
                              (let [v (get-in x [:data :properties "value"])] (when (string? v) [v]))))]
    (loop [todo (vec (wants c)) seen #{(get-in c [:data :id])} out []]
      (if-let [id (peek todo)]
        (if-let [x (and (not (seen id)) (by-id id))]
          (recur (into (pop todo) (wants x)) (conj seen id) (conj out x))
          (recur (pop todo) seen out))
        ;; value types, then interfaces, then the rest: what is named exists first
        (vec (sort-by #(case (get-in % [:data :kind]) :value-type 0 :interface 1 2) (reverse out)))))))

(defn- vocab-event
  "The ONE `change` a type or relation card writes when accepted, with the
   cards of the same pile it depends on (`deps`) written first; nil when the
   ontology lacks nothing of them."
  [c kg & [deps]]
  (let [cs (concat deps [c])
        ops (vec (mapcat #(vocab-ops % kg (link-kinds cs)) cs))]
    (when (seq ops) {:ev/type :change :ops ops})))

(defn- not-linked
  "In one plain sentence each: the links of type cards `cs` that stay out (`left-out`)."
  [cs kg]
  (for [c cs :when (= :type (:card c)) :let [xs (seq (left-out c kg (link-kinds cs)))] :when xs]
    (t :chat/vocab-not-interface {"{title}" (get-in c [:data :title]) "{names}" (str/join ", " (map #(get-in kg [:concepts % :title] %) xs))})))

(defn- nothing-added!
  "Said when what was accepted writes nothing, for the ontology holds it all:
   one message for a run of them."
  [title]
  (swap! msgs (fn [ms]
                (let [names (conj (vec (:nothing (peek ms))) title)]
                  (conj (if (:nothing (peek ms)) (pop ms) ms)
                        {:who :sys :nothing names :text (t :chat/vocab-nothing {"{names}" (str/join ", " (distinct names))})})))))

(defn- as-held!
  "The ONE way to a write that depends on what ontology graph `gid` holds —
   a type or relation card, a missing type or relation, a probed question's
   relation: `gid` pulled first, then `f`, so what exists is judged as the
   server holds it NOW (2026-12-26: a type a colleague added while the
   document was read was overwritten; a hidden tab does not pull). A promise
   of `f`'s answer, or of the error: with no connection it is said and nothing
   is written; nor when the person went to another graph meanwhile."
  [gid f]
  (let [home @store/current]
    (p/then (sync/pulled! gid)
            (fn [err] (cond err err
                            (not= home @store/current) {:error :wrong-graph}
                            :else (f))))))

(defn- add-lacking!
  "Type and relation cards `cs` into ontology graph `oid` — the open graph, or
   the one it is on — which gets only what it lacks (`vocab-ops`). A promise of
   nil, ::nothing when it lacks none of it, or the error."
  [oid cs]
  (as-held! oid
            (fn []
              (let [kg (store/kg-of oid) ops (vec (mapcat #(vocab-ops % kg (link-kinds cs)) cs))]
                (cond (seq ops) (if (= oid @store/current) (store/append! {:ev/type :change :ops ops}) (store/add-to-ontology! oid ops))
                      ;; what the caller writes next may use it: the open graph's copy has it too
                      :else (p/let [_ (when (not= oid @store/current) (@store/await-copy @store/current))] ::nothing))))))

(defn- ontology-intake!
  "A document (or typed text) into the open ontology graph: a Turtle/edn file
   is parsed; anything else is read by the model, part by part. `said` and
   `hist` as in content-intake!."
  [home d text & [said hist]]
  (let [hist (or hist (history (when d context/doc-recent)))
        ;; words typed, or a changeset picked: a person asked — a document only adds what is lacking
        asked? (or (nil? d) (boolean (:changeset? d)))]
  ;; nil text = the triage card already showed this drop
  (when (some? text)
    (swap! msgs conj {:who :user :text (cond-> text d (str (when (seq text) "\n") (t :chat/file-tag) (:name d)))}))
  (reset! graph home) (reset! doc nil)
  (when (empty? @cards) (reset! decided 0))
  (cond
    ;; a long document, or several (`server-read?`): read by a run on the server
    (and d (:text d) (not (ontology-file? d)) (not (:resume d)) (server-read? [d]))
    (server-read! home [d] d)
    (and d (ontology-file? d))
    (let [{:keys [profile error report]} (store/read-profile (:text d) (:name d))]
      (if error
        (swap! msgs conj {:who :sys :text (str (t :chat/error-prefix) (pr-str (:detail error)))})
        (let [_ (when-let [w (store/left-out-words report)]
                  ;; the hierarchy, individuals … — and owl:imports, named, not followed: a published version is included on the ontology page
                  (swap! msgs conj {:who :sys :text w}))
              cs (profile->cards profile (store/kg))
              said! #(swap! msgs conj {:who :llm :text (with-tally d % (t :chat/vocab-proposed {"{t}" (count (filter (fn [c] (= :type (:card c))) cs))
                                                                                                "{r}" (count (filter (fn [c] (= :relation (:card c))) cs))}))})]
          (swap! cards into cs)
          (if (:auto? d) (p/then (auto-accept! home cs) said!) (said! 0)))))
    ;; part by part, each part's cards shown as it comes back, with «part i of n»
    ;; (2026-12-07: a long PDF into a new model hung with nothing shown — cards
    ;; came only after the last part, and a graph switch ended it in silence)
    ;; a reading continued (`continue-reading!`) brings its parts, their statuses
    ;; and the pile's type and relation cards for the digest (:resume)
    :else
    (let [{:keys [resume]} d
          parts (or (:parts resume) (mapv #(assoc % :status :waiting) (if d (fold/text-chunks (:text d) chunk-chars) [{:text (or said text)}])))
          known (fn [] (let [v (fold/defined (store/kg))]
                         ;; i18n-ignore
                         (str "\n\nУже в онтологии — типы:\n" (profile/node-type-lines v)
                              ;; what its includes wrote (wiki/Ontology-Includes.md § 2.6): implemented or narrowed, never changed
                              (when-let [xs (seq (sort (keep (fn [[id c]] (when (fold/included? c) (str id))) (:concepts (store/kg)))))]
                                ;; i18n-ignore
                                (str "\nВКЛЮЧЕНО из других онтологий (только читать — реализуй или сужай, не меняй и не предлагай заново): " (str/join ", " xs)))
                              ;; i18n-ignore
                              "\nсвязи:\n" (profile/relation-lines v)
                              ;; the typed model as declared (graph-tools/declared-lines): a field
                              ;; is introduced once, a value type reused — never a second owner
                              (when-let [d (gt/declared-lines v)]
                                ;; i18n-ignore
                                (str "\nобъявления онтологии (поле, которое уже есть, не вводи второй раз; общее нескольким типам — через интерфейс):" d)))))
          card-key (fn [{:keys [card data]}] [card (:id data) (:from data) (:to data)])
          ;; what the earlier parts proposed: this run's cards after the ones a
          ;; continued reading found in the pile, each card once
          proposed-so-far (fn [types relations interfaces value-types]
                            (let [now (vocab-cards types relations (store/kg) interfaces value-types)
                                  ks (set (map card-key now))]
                              (concat (remove #(ks (card-key %)) (:seed resume)) now)))
          track? (or (some? resume) (some? (track-reading! home :model d said parts)))
          read-part (fn [{:keys [types relations interfaces value-types notes seen] :as acc} {part :text i :i n :n}]
                     ;; with the read and view tools: «покажи …» in an ontology graph is a
                     ;; map request, not material (2026-12-03: it came back as type cards)
                     (-> (ask-with-tools! (str vocab-instruction (perspective-block d) (hands d)
                                               ;; an empty ontology designed from words: the person's language
                                               (model-language (and (nil? d) (nil? (fold/content-locale (store/kg))))) (answer-language) (known)
                                               ;; what the earlier parts proposed (the rolling digest): a part
                                               ;; reuses an id for the same thing under another name
                                               (when-let [dg (cards-digest (proposed-so-far types relations interfaces value-types))]
                                                 ;; i18n-ignore
                                                 (str "\n\nСводка того, что уже предложено из ПРЕДЫДУЩИХ частей этого материала (id «название» [вид]: смысл; связи — a —id→ b):\n" dg
                                                      ;; i18n-ignore
                                                      "\nЕсли эта часть говорит о том же виде вещей или той же связи под другим именем — возьми id из сводки, второй тип не вводи;"
                                                      ;; i18n-ignore
                                                      " новые подробности (поля, описание) давай с тем же id. Связи между типами этой части и типами из сводки предлагай с их id.")))
                                          (cond-> (or said text)
                                            ;; i18n-ignore
                                            d (str "\n\nМатериал из файла «" (:name d) "»" (when (> n 1) (str ", часть " (inc i) " из " n)) ":\n" part))
                                          (llm/long-reply-cap :design)
                                          ;; typed words (no document): an answer in prose is the answer
                                          (nil? d)
                                          hist
                                          ;; the ontology designed — from a document or from words
                                          :design
                                          d)
                         (p/then (fn [ops]
                                   (if-not (store/append-to? home)
                                     (assoc acc :moved true)
                                     ;; the relation the reply names as the ORDER of steps (real-model
                                     ;; run 2026-11-20: a numbered regulation's steps never got ordered)
                                     (let [types (into types (remove (fn [x] (some #(= (:id %) (:id x)) types)) (:types ops)))
                                           relations (into relations (map #(cond-> % (and (seq (:ordering ops)) (= (:ordering ops) (:id %))) (assoc :ordering? true))
                                                                          (:relations ops)))
                                           interfaces (into interfaces (:interfaces ops))
                                           value-types (into value-types (:value_types ops))
                                           ;; the cards of every part so far (an earlier type's title rides along),
                                           ;; only those not shown yet — a decided one never comes back
                                           fresh (vec (remove #(seen (card-key %)) (vocab-cards types relations (store/kg) interfaces value-types asked?)))
                                           ctx {:kg (store/kg) :graph-id @store/current}]
                                       (swap! cards into fresh)
                                       ;; proposed actions (create-model, open-graph …): one-tap cards, as in a data graph
                                       (when-not d (swap! cards into (keep #(when ((intake-acts) (str (:name %))) (tools/action-card ctx %)) (:actions ops))))
                                       ;; «Accept everything it proposes»: this part's cards, as they arrive
                                       (p/let [n (if (:auto? d) (auto-accept! home fresh) 0)]
                                         (assoc acc :types types :relations relations :interfaces interfaces :value-types value-types
                                                :notes (conj notes (:note ops)) :seen (into seen (map card-key fresh))
                                                :proposed (into (:proposed acc) fresh) :accepted (+ (:accepted acc) n)))))))))]
      (reset! busy true) (reset! stop? false)
      (when d (start-reading! d [:types :relations] parts))
      ;; a reply cut at the output cap is read again in halves, as a data graph's
      ;; is: a typed design of a dense document (fields, enums) passes 4096 tokens
      (-> (read-parts! {:ps parts :cuts (:cuts resume []) :todo (:todo resume :waiting) :step :types :track? track? :split? true}
                       {:types [] :relations [] :interfaces [] :value-types [] :notes [] :proposed [] :accepted 0
                        :seen (set (map card-key @cards))}
                       read-part)
          (p/then (fn [{:keys [moved proposed notes parts accepted]}]
                    (when track? (reading-ended! parts))
                    (swap! msgs conj
                           (cond
                             ;; the graph changed meanwhile: said, never a silent end
                             moved {:who :sys :text (t :chat/vocab-moved {"{graph}" (store/graph-title home)})}
                             ;; a map request proposes nothing: its note alone
                             (and (empty? proposed) (some not-empty notes)) {:who :llm :text (some not-empty notes)}
                             :else (cond-> {:who :llm
                                            :text (with-tally d accepted
                                                    (str (some not-empty notes) (when (some not-empty notes) "\n\n")
                                                         (t :chat/vocab-proposed {"{t}" (count (filter #(= :type (:card %)) proposed))
                                                                                 "{r}" (count (filter #(= :relation (:card %)) proposed))})))}
                                     (seq proposed) (assoc :cards (mapv context/card-ref proposed)))))))
          (p/catch (fn [e] (swap! msgs conj {:who :sys :text (str (t :chat/error-prefix) (ex-message e))})))
          (p/finally #(do (reset! busy false) (reset! progress nil))))))))

;; --- the one door: nothing open → ask first (wiki/Ontology-Graph.md) --------

(defn nothing-open?
  "«Nothing open» (Denis 2026-11-19, «context matters»): the open graph is
   empty, bound to no ontology and describes no types — a fresh «Мой граф»
   or a just-made graph (not a learner's personal one). Anything else takes
   a document as its extension."
  []
  (let [kg (store/kg)]
    (and (empty? (:concepts kg)) (empty? (:proposals kg))
         (not (:ontology-graph? kg)) (nil? (:ontology kg))
         ;; a learner's own graph is built FROM their material: content, by
         ;; the choice that made it (build-from-material) — never asked again
         (not (store/personal?)))))

(defn- doc-stem "A file's name without its extension." [d]
  (str/replace (str (:name d)) #"\.[^.]+$" ""))

(defn- own-model
  "The open data graph's model when it can grow here: an ontology graph of
   this device, never a demo's shared original (the Learning model is one).
   nil else."
  []
  (let [oid (or (get-in (store/kg) [:ontology :graph])
                (:ontology (some #(when (= @store/current (:id %)) %) @store/graphs)))]
    (when (and (string? oid) (not= fold/types-ontology oid) (not (store/demo-original? oid)) (store/graph-on-device? oid))
      oid)))

(defn- asks-first?
  "Does a document dropped now wait in the triage card? Everywhere (Denis
   2026-12-07: «upload files to extract ontology in AI assistant»; a model
   graph too since 2026-12-15 — it asks what the model is to describe) but a
   learner's own graph, built FROM their material."
  []
  (not (store/personal?)))

(defn- triage!
  "The document waits in a card that asks what to do with it: extract a
   model from it (the default with nothing open and for a vocabulary file —
   never a course by default: a team's document became one, 2026-12-05), add
   its content to the open data graph (that graph's default), or its types to
   that graph's model. Where a document is read at once (`asks-first?`
   false) it waits here only past today's budget: \"here\", no choice of
   what, only of how much. The card names the size, the parts and the cost
   and offers «Read all» (the default within the budget), «Only the first
   100 000 characters», or a PDF's pages from–to. `text`/`said`: words typed
   with the file, the model reads them with it."
  [home d & [text said]]
  (reset! graph home) (reset! doc nil)
  (when (empty? @cards) (reset! decided 0))
  (swap! msgs conj {:who :user :text (str text (when (seq text) "\n") (t :chat/file-tag) (:name d))})
  (let [n (count (:text d))]
    (swap! cards (fn [cs] (vec (cons {:card :triage
                                      :data {:id (str "triage-" (random-uuid)) :doc d :said (not-empty said) :perspective "data"
                                             :chars n :parts (count (fold/text-chunks (:text d) chunk-chars))
                                             :extent (if (and (> n first-chars) (over-budget? d)) "first" "all")
                                             :from 1 :to (:pages d)
                                             :choice (cond (not (asks-first?)) "here"
                                                           ;; a model graph: its types and links, into this model
                                                           (:ontology-graph? (store/kg)) "here"
                                                           (or (nil? home) (nothing-open?) (ontology-file? d)) "model"
                                                           :else "content")}}
                                     cs))))))

(defn- with-text
  "Promise of document `d` with its text: as attached, else — a card of a
   sitting saved and loaded back keeps no text (`slice`) — the graph's
   source as the upload stored it (blobs, src-….md), cut to the extent read."
  [d]
  (if (:text d)
    (p/resolved d)
    (p/let [text (blobs/get-text (str (:source-id d) ".md"))]
      (assoc d :text (doc-extent (subs text 0 (min (count text) max-doc-chars)) (:extent d))))))

(declare content-intake! data-intake! resolve-card!)

(defn- ready-models
  "The whole ontology graphs a graph can be put on — this device's and the
   server's, as the «new graph» form offers them (a shipped pack is included,
   never bound): [{:id :title}]."
  []
  (let [l @sync/listed]
    (->> (concat (store/ontology-graphs)
                 (when (sequential? l) (filter #(and (= fold/types-ontology (:ontology %)) (not (:archived %))) l)))
         (filter #(and (store/whole-ontology? (:id %)) (not (schema/pack? (:id %)))))
         (reduce (fn [acc r] (if (some #(= (:id r) (:id %)) acc) acc (conj acc r))) []))))

(defn- derive-card
  "The pinned fill step after a model read from `doc`: fill `gid` from it —
   nil: a new graph on the model, named after the file."
  [doc oid gid]
  (when-not (ontology-file? doc)
    (swap! cards conj {:card :derive-next :data (cond-> {:id (str "derive-" oid) :doc doc :ontology oid} gid (assoc :graph gid))})))

(defn triage-go!
  "The author's answer. \"model\": with nothing open, a model graph «<title>
   — онтология» is made and this graph bound to it (`store/model-for!`); with a
   data graph open, or none, a NEW model «<file> — онтология» — the open graph
   keeps its own. Either way the document is read THERE as types and
   relations (a vocabulary file parsed) and a pinned card fills a graph from
   the same document once they are decided. \"content\": the document read
   into the open data graph. \"types\": into the open graph's model, as type
   and relation cards — the graph's copy follows. An ontology graph's id:
   a graph on that model (this one, or a new one named after the file), the
   document read as its content. \"here\": read into the open graph as a
   document sent there is (an ontology graph, a learner's own). Every
   choice reads the extent picked: all, the first 100 000 characters, or
   pages from–to (kept as the document's :extent, so continuing the reading
   cuts the same text)."
  [{:keys [data] :as c}]
  (let [{:keys [choice said extent from to perspective own auto]} data
        ext (case extent "first" {:first first-chars} "pages" {:pages (vec (sort [(or from 1) (or to from 1)]))} nil)
        home @store/current
        empty-open? (and home (nothing-open?))
        ;; the work moves to another graph: cards left here would follow it
        leave! #(or (empty? @cards) (new-conversation!))]
    ;; read into a read-only example: the card waits for a copy (a new model is no write here)
    (if (and home (store/read-only? home) (not= "model" choice) (not (and (= "here" choice) (:ontology-graph? (store/kg)))))
      (offer-copy! {:triage c})
      (do
    (resolve-card! c)
    ;; «Go» reads the file from the start, as Send did before the card: an
    ;; unfinished reading of the same source is dropped, not continued
    (when (and (get-in data [:doc :source-id]) (= (get-in data [:doc :source-id]) (:source @reading)))
      (reset! reading nil))
    (-> (with-text (:doc data))
        (p/catch (fn [_] (swap! msgs conj {:who :sys :text (t :chat/resume-no-text {"{name}" (get-in data [:doc :name])})}) nil))
        (p/then
         (fn [d]
           (when d
           (let [doc (cond-> d
                       ext (-> (update :text doc-extent ext) (assoc :extent ext))
                       ;; «Accept everything it proposes»: the reading, and the fill step after a model, carry it
                       auto (assoc :auto? true))
                 ;; what the model describes: only a reading INTO a model asks it
                 onto? (:ontology-graph? (store/kg))
                 lens (cond-> doc (or (#{"model" "types"} choice) (and onto? (= "here" choice))) (assoc :perspective perspective :own own))]
             (case choice
               "model"
               (when (leave!)
                 (if empty-open?
                   (store/after! (store/model-for! home (t :ui/model-title {"{title}" (store/graph-title home)}))
                                 (fn [oid] (when oid (ontology-intake! oid lens nil said) (derive-card doc oid home))))
                   (when-let [oid (store/new-ontology-graph! (t :ui/model-title {"{title}" (doc-stem doc)}))]
                     (ontology-intake! oid lens nil said)
                     (derive-card doc oid nil))))
               "content" (data-intake! home doc nil said)
               "here" (if onto?
                        (ontology-intake! home lens nil said)
                        (data-intake! home doc nil said))
               "types"
               (let [oid (own-model)]
                 (when (and oid (leave!) (store/switch-graph! oid))
                   (ontology-intake! oid lens nil said)
                   (derive-card doc oid home)))
               (if home
                 (store/after! (store/bind! home choice)
                               #(if % (reset! store/last-error %) (content-intake! home doc nil said)))
                 (store/after! (store/create-graph! (doc-stem doc) choice)
                               #(when % (data-intake! % doc nil said))))))))))))))

(defn design-model!
  "A model the person asked for in words (the assistant's create-model, the
   /ontology command), just made and open as `oid`: the model proposes its
   design as cards — types, shared fields in interfaces, value formats and
   relations, by the principles (`design.cljc`, in `vocab-instruction`) —
   and a pinned card runs the model check (`typing/problems`, computed) once
   they are decided. `data-gid`: the data graph made with it, if any."
  [oid title about & [data-gid]]
  (when (= oid @store/current)
    (when (empty? @cards) (reset! decided 0))
    (swap! cards conj {:card :model-check :data (cond-> {:id (str "check-" oid) :ontology oid} data-gid (assoc :graph data-gid))})
    (when (llm/ready?)
      (ontology-intake! oid nil nil
                        (str
                         ;; i18n-ignore
                         "Спроектируй онтологию «" title "»" (when (seq about) (str ": " about))
                         ;; i18n-ignore
                         (if (seq about) ". Предложи по этому описанию, по принципам:" ". Материала нет — предложи сам, по принципам:")
                         ;; i18n-ignore
                         " основные типы (виды вещей), общие для нескольких типов поля — через интерфейсы, форматы значений (value_types) там, где у значения есть правило,"
                         ;; i18n-ignore
                         " поля типов (что обязательно, что идентифицирует) и связи между типами. Начни с главного: 4–10 типов.")))))

(defn- content-intake!
  "A document (or typed text) read into the open data graph as topic and
   link cards — the two-step intake. `said` = what the model reads of the
   typed text when it differs from what the chat shows (mentions' ids). A
   reading continued (`continue-reading!`) brings its parts, their statuses
   and the document's topics already in the graph, for the digest (:resume)."
  [home d text & [said hist]]
  (let [{:keys [resume]} d
        ;; the conversation so far, before this turn joins it: a document's
        ;; parts carry only the summary and the last few messages
        hist (or hist (history (when d context/doc-recent)))
        before (set @cards)
        parts (or (:parts resume)
                  (mapv #(assoc % :status :waiting) (if d (fold/text-chunks (:text d) chunk-chars) [{:text (or said text)}])))
        seed (vec (:prior resume))
        material (fn [{part :text n :n}]
                   (cond-> (or said text)
                     ;; i18n-ignore — the material's framing for the model, not shown
                     d (str "\n\nМатериал из файла «" (:name d) "»"
                            ;; i18n-ignore
                            (when (:pages d) " (постранично)")
                            ;; i18n-ignore
                            (when (> n 1) (str ", часть из " n))
                            ":\n" part)))]
  ;; nil text = the triage card already showed this drop
  (when (some? text)
    (swap! msgs conj {:who :user :text (cond-> text
                                         d (str (when (seq text) "\n") (t :chat/file-tag) (:name d)))}))
  (when (empty? @cards) (reset! decided 0))
  (reset! graph home)
  (reset! doc nil)
  (reset! stop? false)
  (reset! busy true)
  (start-reading! d [:topics :links] parts)
  ;; a part whose reply arrives cut at the provider's output cap (no valid
  ;; JSON) is read again in halves (`read-parts!`) — a dense process document
  ;; answered 7.5–9.3k tokens per 20k-char part against a 4096 cap and lost
  ;; every part (business dogfood 2026-10-15)
  (let [ui (atom nil)   ; a typed answer's interface (one part: no document)
        track? (or (some? resume) (some? (track-reading! home :data d (or said text) parts)))]
    (-> (read-parts! {:ps parts :cuts (:cuts resume []) :todo (:todo resume :waiting) :step :concepts :track? track? :split? true}
                     {:prior seed :dropped 0 :notes [] :accepted 0 :held 0}
                     (fn [{:keys [prior dropped notes accepted held] :as acc} part]
                       (let [before (set @cards)]
                         (p/let [r (intake-part! home d (material part) prior #(swap! progress assoc :step %) hist)
                                 ;; «Accept everything it proposes»: this part's cards, as they arrive
                                 n (if (:auto? d) (auto-accept! home (remove before @cards)) 0)]
                           (when (some? (:ui r)) (reset! ui (:ui r)))
                           (assoc acc :prior (into prior (:concepts r)) :dropped (+ dropped (:dropped r)) :notes (conj notes (:note r))
                                  :accepted (+ accepted n) :held (+ held (:held r 0)))))))
        (p/then (fn [{:keys [parts prior dropped notes accepted held]}]
                  (let [n (count parts)
                        i (count (filter #(#{:done :failed} (:status %)) parts))
                        c (- (count prior) (count seed))]
                    (when track? (reading-ended! parts))
                    (swap! msgs conj
                           (merge {:who :llm
                                   :text (with-tally d accepted
                                           (cond
                                             (< i n) (i18n/tk (fold/graph-kind (store/kg)) :chat/parts-stopped {"{i}" i "{n}" n "{c}" c})
                                             (> n 1) (i18n/tk (fold/graph-kind (store/kg)) :chat/parts-done {"{n}" n "{c}" c})
                                             (pos? held) (str (some #(when (seq %) (str % "\n\n")) notes) (t :chat/read-only-held {"{n}" held}))
                                             ;; «ready» only when something was proposed (issue #14)
                                             :else (or (some not-empty notes) (cond @ui "" (pos? c) (t :chat/proposals-note) :else (t :chat/nothing-proposed)))))}
                                  (when-let [cs (turn-cards before)] {:cards cs})
                                  (a2ui/take! surfaces @ui)))
                    (when (pos? dropped)
                      (swap! msgs conj {:who :sys :text (t :chat/dropped {"{n}" dropped})}))
                    (when (and (pos? held) (nil? d)) (offer-copy! {:intake (or said text) :typed text}))
                    (when (and d (= i n) (store/append-to? home)) (add-missing-steps! d prior)))))
        (p/catch (fn [e]
                   (swap! msgs conj {:who :sys :text (if (:wrong-graph (ex-data e))
                                                       (t :chat/wrong-graph)
                                                       (str (t :chat/error-prefix) (ex-message e)))})))
        (p/finally #(do (reset! busy false) (reset! progress nil)))))))

(declare command? run-command! said-with)

(defn when-typed!
  "`f` once the open graph's model has its types (a graph just made, its
   model's copy filled in by the server's answer) — at most 10 s, then `f`
   all the same."
  [f]
  (let [t0 (js/Date.now)]
    ((fn wait []
       (if (or (seq (profile/node-types (store/profile))) (> (- (js/Date.now) t0) 10000))
         (f)
         (js/setTimeout wait 150))))))

;; --- documents read ON THE SERVER (harness slice 1, wiki/Harness.md § 3) -------
;; ONLY what the browser's intake cannot do goes to the server until slice 2 brings
;; its features there (links between topics, typed fields, the file card's
;; perspective, «accept everything»): a document of more than `server-parts` parts,
;; or several documents at once. It is read by a RUN on the server
;; (loretile.server.sessions): it survives a closed tab, keeps its memory in a
;; SESSION GRAPH (the sitting's `run` names it — a reload reattaches), and has a
;; Stop. Before it starts, an ESTIMATE (parts, units of text, share of today's
;; limit) with Start / Cancel. When it has ended, its candidates become the
;; intake's topic cards — on its home graph, whenever the person is there, ONCE
;; across tabs (the server's `offered`) — each citing its passages; nothing is
;; written to the graph until a card is accepted. A session is the person's alone.

(defonce server-sessions (r/atom nil))   ; the person's sessions as the server last listed them (/sessions, the palette)
(defonce run-estimate (r/atom nil))      ; a server read asked about before it starts: {:home :docs :estimate}
(def ^:private server-parts 20)

(defn session!
  "POST api/session `body` as this person (EDN both ways) → promise of the
   answer; a refusal rejects with the server's reason, an answer that cannot
   be read with its text: never taken for «nothing proposed»."
  [body]
  (-> (js/fetch "api/session" #js {:method "POST" :headers #js {"content-type" "application/edn"}
                                   :body (pr-str (assoc body :author (select-keys (ident/current) [:id :name])))})
      (p/then (fn [^js r] (p/let [text (.text r)
                                  [read? v] (try [true (cljs.reader/read-string text)] (catch :default _ [false {:error text}]))]
                            (if (and read? (.-ok r)) v (p/rejected (ex-info (str (or (:error v) (str "HTTP " (.-status r)))) {:status (.-status r)}))))))))

(defn server-read?
  "Is `docs` read on the server — several, or one of more than `server-parts`
   parts (what the browser's intake cannot carry)?"
  [docs]
  (or (> (count docs) 1)
      (> (count (fold/text-chunks (str (:text (first docs))) chunk-chars)) server-parts)))

(defn- ended? [state] (contains? #{"done" "stopped" "failed"} state))

(def ^:private why-keys
  {"daily-cap" :chat/run-why-daily-cap "retry" :chat/run-why-retry "not-configured" :chat/run-why-not-configured
   "model-refused" :chat/run-why-model-refused "retries" :chat/run-why-retries "token-limit" :chat/run-why-token-limit
   "cap-day-ended" :chat/run-why-cap-day-ended "internal" :chat/run-why-internal "session-1.0" :chat/run-why-session-old
   ;; a step done after it was tried again: why, said in the past (the trajectory)
   "retried" :chat/run-why-retried})

(defn run-why
  "A run's error (sessions.clj's `code|a|b`) in the reader's words, or nil."
  [error]
  (when (seq error)
    (let [[code a b] (str/split (str error) #"\|" 3)]
      (t (get why-keys code :chat/run-why-internal) {"{a}" (or a code) "{b}" (or b "")}))))

(defonce ^:private offering (atom nil))   ; the session whose cards this tab is claiming now (never saved)

(defn- session-card
  "A card made from server session `session`'s candidate `c`: which one it
   is, and the passages it rests on (the first five) — so a decision is
   written back to the session (`decided-back!`)."
  [card session c]
  (assoc card :session session :candidate (:candidate c) :passages (vec (take 5 (:passages c)))))

(defn- candidate-cards
  "A session's open candidates → the cards the browser's intake makes of the
   same things: a node → a topic card (typed fields, its doubt), or — one the
   graph holds already (`existing`) — an edit card of the fields it adds; a
   link → a link card (the engine's signals); types, interfaces, value types
   and relations → the ontology's cards (`vocab-cards`); a contradiction → a
   card asking which side is right. None is a proposal in the graph
   (`:no-proposal`): nothing is written until a card is accepted. What the
   graph or the pile holds already is left out."
  [session {cs :candidates xs :contradictions qs :questions}]
  (let [kg (store/kg)
        of (fn [& ks] (filter #((set ks) (:kind %)) cs))
        node-data (fn [c] (cond-> {:id (:id c) :title (:title c) :definition (str (:definition c))
                                   :evidence (str (:quote (first (:passages c))))}
                            (:type c) (assoc :type (:type c))
                            (map? (:properties c)) (assoc :properties (:properties c))
                            (:unsure c) (assoc :unsure (:unsure c))))
        nodes (remove :existing (of "node"))
        by-id (into {} (map (juxt :id identity)) nodes)
        fresh (new-nodes (map node-data nodes))
        edits (for [c (of "node") :when (:existing c)
                    :let [n (get-in kg [:concepts (:existing c)])
                          payload (when n (edit-of n {:properties (:properties c)}))]
                    :when payload]
                (session-card {:card :change :ev (based (ops/edit (:existing c) payload :material))
                               :data {:id (str "chg-" (:existing c)) :kind :edit :concept (:existing c) :title (:title n)
                                      :lines (edit-lines n payload)}}
                              session c))
        links (of "link")
        by-link (into {} (map (fn [c] [(select-keys (:proposal c) [:from :to :type]) c])) links)
        fresh-links (new-edges (for [c links :let [p (:proposal c)]]
                                 (cond-> {:from (:from p) :to (:to p) :type (:type p) :why (:why p)
                                          :signals (mapv #(signal-text (update % :sig keyword)) (:signals p))}
                                   (:unsure p) (assoc :unsure (:unsure p)))))
        vocab (fn [k] (map #(assoc (:proposal %) :evidence (or (:evidence (:proposal %)) (:quote (first (:passages %))))) (of k)))
        by-vocab (into {} (for [c (of "type" "interface" "value-type" "relation")]
                            [(if (= "relation" (:kind c)) [(:kind c) (:id c) (get-in c [:proposal :from]) (get-in c [:proposal :to])] [(:kind c) (:id c)]) c]))
        pile (set (keep #(when (#{:type :relation} (:card %)) [(:card %) (get-in % [:data :id]) (get-in % [:data :from]) (get-in % [:data :to])]) @cards))
        vcards (for [{:keys [card data] :as v} (vocab-cards (vocab "type") (vocab "relation") kg (vocab "interface") (vocab "value-type"))
                     :when (not (pile [card (:id data) (:from data) (:to data)]))
                     :let [c (if (= :relation card)
                               ;; its ends as resolved, else as the model named them
                               (or (by-vocab ["relation" (:id data) (:from data) (:to data)])
                                   (some (fn [[[k id] x]] (when (and (= "relation" k) (= id (:id data))) x)) by-vocab))
                               (by-vocab [(case (:kind data) :interface "interface" :value-type "value-type" "type") (:id data)]))]]
                 (cond->> v c (#(session-card % session c))))]
    ;; contradictions first: which value is right decides what the cards after them propose
    (vec (concat (for [x xs]
                   {:card :contradiction :session session :data (assoc x :id (:contradiction x))})
                 vcards
                 (for [d fresh] (session-card {:card :concept :data d :objects [] :questions [] :no-proposal true} session (by-id (:id d))))
                 edits
                 (for [e fresh-links] (session-card {:card :edge :data e :no-proposal true} session (by-link (select-keys e [:from :to :type]))))
                 ;; a question the reading raised: put to colleagues only when accepted (`question-asked!`)
                 (for [{:keys [question text concept evidence]} qs :when (seq text)]
                   {:card :question :session session :question-id question
                    :data (cond-> {:question text :concept concept} (seq evidence) (assoc :evidence evidence))})))))

(defn- decided-back!
  "Card `c` of a server session decided (`outcome` \"accepted\" |
   \"rejected\"): the session records the Decision — who, when — and what
   the candidate BECAME in this graph. Fire and forget: the graph's write
   stands either way."
  [c outcome]
  (cond
    ;; a question the reading raised: put to colleagues, or dismissed — so it is offered no more
    (and (:session c) (:question-id c))
    (p/catch (session! {:op "question" :session (:session c) :question (:question-id c)
                        :outcome (if (= "accepted" outcome) "asked" "dismissed")})
             (fn [_] nil))
    (:candidate c)
    (let [s (:session c)
          d (:data c)
          id (case (:card c)
               (:concept :type) (:id d)
               :change (:concept d)
               (str (:from d) " " (name (or (:type d) (:id d) "")) " " (:to d)))]
      (p/catch (session! {:op "decided" :session s :candidate (:candidate c) :outcome outcome
                          :became {:graph @store/current :id (str id)}})
               (fn [_] nil)))))

(defn contradiction-decide!
  "The person settles contradiction card `c`: `passage` the side found right
   (nil: the graph's value stands). The session records it as a Decision and
   only the winner is proposed: the candidate's topic card takes the chosen
   value; its edit card (a node the graph holds) is made again from the
   candidate's fields — one left with nothing to change says so in the
   sitting; a node already accepted (it `became` one — «accept everything»
   took it first) or held by the graph with no card left gets an edit card
   of that field. The card the answer changes takes the contradiction's
   place in the pile: what the person just decided is in front of them."
  [c passage]
  (let [{:keys [session data]} c]
    (-> (session! {:op "decide" :session session :contradiction (:id data) :passage passage})
        (p/then (fn [{cand :candidate}]
                  (decided-as! c :accepted)
                  (swap! decided inc)
                  (let [cur (when (and passage cand) (some #(when (= (:candidate cand) (:candidate %)) %) @cards))
                        kg (store/kg)
                        edit (fn [nid ps id]
                               (let [n (get-in kg [:concepts nid])
                                     payload (when n (edit-of n {:properties ps}))]
                                 (when payload
                                   (session-card {:card :change :ev (based (ops/edit nid payload :material))
                                                  :data {:id id :kind :edit :concept nid :title (:title n) :lines (edit-lines n payload)}}
                                                 session cand))))
                        target (when (and passage cand)
                                 (or (:existing cand)
                                     (when (= @store/current (get-in cand [:became :graph])) (get-in cand [:became :id]))))
                        next (cond
                               (nil? (and passage cand)) nil
                               (and cur (= :change (:card cur)))
                               (or (edit (:concept (:data cur)) (:properties cand) (get-in cur [:data :id]))
                                   ;; the graph holds all it said now: never a card gone in silence
                                   (do (swap! msgs conj {:who :sys :text (t :chat/edit-nothing-left {"{title}" (get-in cur [:data :title])})}) nil))
                               cur (assoc-in cur [:data :properties] (:properties cand))
                               target (edit target (select-keys (:properties cand) [(:field data)]) (str "chg-" target "-" (:field data))))]
                    (swap! cards (fn [cs] (vec (mapcat #(cond (= % c) (if next [next] []) (and cur (identical? % cur)) [] :else [%]) cs)))))))
        (p/catch (fn [e] (swap! msgs conj {:who :sys :text (str (t :chat/error-prefix) (ex-message e))}))))))

(declare auto-accept! auto-tally)

(defn- offer-candidates!
  "The session's open candidates → cards (`candidate-cards`), each with the
   passages it rests on. Only on its home graph, and ONCE across tabs: the
   server's `offered` claim says which tab shows them, `shown` (after the
   sitting is saved with them) ends it — a claim never confirmed (a tab
   closed between) lapses and another tab, or this one 5 s later, claims
   again. A reading started with «Accept everything it proposes» accepts
   them as the intake does (`auto-accept!`: dependencies first, refused ones
   left with why, the unsure ones put to colleagues, nothing marked
   reviewed) — as this person, through the guard."
  [{:keys [session auto] home :graph}]
  (when (and (= session (:session @run)) (= home @store/current) (not (:offered? @run)) (not= session @offering))
    (reset! offering session)
    (-> (p/let [{first? :first} (session! {:op "offered" :session session})
                found (when first? (session! {:op "candidates" :session session}))]
          (if (and first? (= session (:session @run)) (= home @store/current))
            (let [fresh (candidate-cards session found)
                  n (count (remove #(= :contradiction (:card %)) fresh))]
              (when (empty? @cards) (reset! decided 0))
              (reset! graph home)
              (swap! cards into fresh)
              (swap! run assoc :offered? true)
              (p/let [accepted (if auto (auto-accept! home fresh) 0)]
                (swap! msgs conj {:who :llm :text (cond-> (if (pos? n) (t :chat/run-offered {"{n}" n}) (t :chat/nothing-proposed))
                                                    auto (str "\n\n" (auto-tally accepted)))})
                (flush-save!)
                (session! {:op "shown" :session session})))
            ;; another tab holds the claim: shown there, or it lapses and is claimed again
            (p/let [s (session! {:op "status" :session session})]
              (if (:offered s)
                (swap! run assoc :offered? true)
                (js/setTimeout #(when (= session (:session @run)) (offer-candidates! @run)) 5000)))))
        (p/finally #(reset! offering nil)))))

(defonce ^:private run-timer (atom nil))
(defn- stop-polling! [] (some-> @run-timer js/clearInterval) (reset! run-timer nil))

;; the sitting's run replaced or dropped: the old one is no longer followed
(defonce ^:private run-replaced
  (add-watch run ::timer (fn [_ _ was now] (when (not= (:session was) (:session now)) (stop-polling!)))))

;; a run that ended while the person was elsewhere: its cards when they come to its home graph
(defonce ^:private run-home
  (add-watch store/current ::run-home
             (fn [_ _ _ now]
               (let [r @run]
                 (when (and r (ended? (:state r)) (not (:offered? r)) (= now (:graph r)))
                   (offer-candidates! r))))))

(defn- watch-run!
  "Follow the sitting's run every 1.5 s until it ends; then offer its candidates."
  []
  (stop-polling!)
  (let [poll (fn poll []
               (when-let [{:keys [session]} @run]
                 (-> (session! {:op "status" :session session})
                     (p/then (fn [s]
                               (when (= session (:session @run))
                                 (swap! run merge (select-keys s [:state :parts :done :candidates :title :error :resumable :auto :kept]))
                                 ;; offered elsewhere (another tab, another sitting): never twice
                                 (when (:offered s) (swap! run assoc :offered? true))
                                 (when (ended? (:state s))
                                   (stop-polling!)
                                   (when-not (:offered? @run) (offer-candidates! @run))))))
                     (p/catch (fn [e] (when (= 404 (:status (ex-data e)))
                                        (stop-polling!)
                                        (swap! run assoc :state "gone")))))))]
    (poll)
    (reset! run-timer (js/setInterval poll 1500))))

(defn- refusal-text
  "Why the server would not read: its 413 / 429 in the reader's words, else its text."
  [e]
  (case (:status (ex-data e))
    413 (t :chat/run-too-big)
    429 (t :chat/run-too-many)
    (str (t :chat/error-prefix) (ex-message e))))

;; --- originals into the server's FILE STORE (harness H2, loretile.server.files) ---
;; A document read on the server goes there first — its original as received and
;; the text read out of it — in parts (`upload!`, progress in `uploading`); the
;; session then names them by reference and reads the text from the store.

(defonce uploading (r/atom nil))   ; the file going up now: {:name :sent :total}

(defn files!
  "POST api/files `body` as this person (EDN both ways) → promise of the
   answer; a refusal rejects with the server's reason."
  [body]
  (-> (js/fetch "api/files" #js {:method "POST" :headers #js {"content-type" "application/edn"}
                                 :body (pr-str (assoc body :author (select-keys (ident/current) [:id :name])))})
      (p/then (fn [^js r] (p/let [text (.text r)
                                  v (try (cljs.reader/read-string text) (catch :default _ {:error text}))]
                            (if (.-ok r) v (p/rejected (ex-info (str (or (:error v) (str "HTTP " (.-status r)))) {:status (.-status r)}))))))))

(defn- b64 "An ArrayBuffer as base64." [^js buf]
  (let [u (js/Uint8Array. buf) n (.-length u) step 0x8000]
    (js/btoa (apply str (for [i (range 0 n step)] (.apply js/String.fromCharCode nil (.subarray u i (min n (+ i step)))))))))

(defn- retrying "f's promise, tried again up to `n` times while it rejects (a part re-sent replaces itself)." [n f]
  (p/catch (f) (fn [e] (if (> n 1) (retrying (dec n) f) (p/rejected e)))))

(defn- sha-b64 "An ArrayBuffer's SHA-256 as S3's x-amz-checksum-sha256 writes it (base64) → promise." [^js buf]
  (p/let [d (blobs/sha-256 buf)]
    (js/btoa (apply str (map #(js/String.fromCharCode %) d)))))

(defn- put-direct!
  "A presigned request {:url :headers} the server gave: `body` PUT straight
   to the bucket → promise of the response's ETag."
  [{:keys [url headers]} body]
  (p/let [^js r (js/fetch url #js {:method "PUT" :headers (clj->js headers) :body body})]
    (if (.-ok r)
      (.get (.-headers r) "ETag")
      (p/rejected (ex-info (str "HTTP " (.-status r)) {:status (.-status r)})))))

(defn- into-bucket!
  "Upload `upload` (the server's start answer `st`) of `buf` sent STRAIGHT
   TO THE BUCKET: one presigned PUT, or each part presigned with its
   checksum — asked 100 at a time, asked again when one failed (expired) —
   then finished by the server with the parts' ETags. Progress in `uploading`."
  [name ^js buf sha {:keys [upload put multipart part-bytes parts]}]
  (let [n (.-byteLength buf)]
    (if-not multipart
      (p/do (retrying 3 (fn [] (p/let [{p :put} (if put {:put put} (files! {:op "urls" :upload upload}))] (put-direct! p buf))))
            (reset! uploading {:name name :sent n :total n})
            (files! {:op "finish" :upload upload :sha256 sha}))
      (p/loop [from 1 etags []]
        (if (> from parts)
          (files! {:op "finish" :upload upload :sha256 sha :etags etags})
          (p/let [nums (range from (min (inc parts) (+ from 100)))
                  slices (mapv #(.slice buf (* (dec %) part-bytes) (min n (* % part-bytes))) nums)
                  cs (p/all (map sha-b64 slices))
                  {us :parts} (files! {:op "urls" :upload upload :from from :checksums (vec cs)})
                  tags (p/loop [k 0 acc []]
                         (if (>= k (count us))
                           acc
                           (p/let [u (nth us k) s (nth slices k)
                                   tag (retrying 3 (let [first? (atom true)]
                                                     (fn [] (p/let [u (if @first? (do (reset! first? false) u)
                                                                          (p/let [{[f] :parts} (files! {:op "urls" :upload upload :from (:n u) :checksums [(nth cs (- (:n u) from))]})] f))]
                                                              (put-direct! u s)))))]
                             (reset! uploading {:name name :sent (min n (* (:n u) part-bytes)) :total n})
                             (p/recur (inc k) (conj acc tag)))))]
            (p/recur (+ from (count nums)) (into etags tags))))))))

(defn upload!
  "Blob `blob` (named `name`) into the server's file store, its progress in
   `uploading` → promise of {:key :sha256 :type :size}. The bytes are always
   sent (the server never says a file is there). A bucket: straight to it,
   presigned (`into-bucket!`);
   else in parts through the server. A failed upload is aborted.
   ponytail: the whole file is read once to hash it (`blobs/sha-256`:
   SubtleCrypto has no streaming digest) — fine to a few hundred MB; hashed in parts past that."
  [^js blob name]
  (-> (p/let [buf (.arrayBuffer blob)
              sha (p/fmap blobs/hex (blobs/sha-256 buf))
              n (.-byteLength buf)
              {:keys [upload part-bytes put multipart] :as st} (files! {:op "start" :size n :name name :sha256 sha})]
        (reset! uploading {:name name :sent 0 :total n})
        (-> (if (or put multipart)
                (into-bucket! name buf sha st)
                (p/loop [i 0]
                  (let [from (* i part-bytes)]
                    (if (< from n)
                      (p/let [to (min n (+ from part-bytes))
                              _ (retrying 3 #(files! {:op "part" :upload upload :index i :data (b64 (.slice buf from to))}))]
                        (reset! uploading {:name name :sent to :total n})
                        (p/recur (inc i)))
                      (files! {:op "finish" :upload upload :sha256 sha})))))
              ;; a failed upload is given up on the server too: its parts never wait for the sweep
              (p/catch (fn [e] (-> (files! {:op "abort" :upload upload})
                                   (p/catch (fn [_] nil))
                                   (p/then (fn [_] (p/rejected e))))))))
      (p/finally #(reset! uploading nil))))

(defn- into-store
  "Document `d` ({:name :text :source-id :file?}) as a session reads it from
   the file store: its original (the picked File, else the graph's source
   blob) and its text uploaded, named by reference. A store that will not
   take them: the text sent along as before."
  [d]
  (let [inline {:name (:name d) :text (:text d) :source (:source-id d)}]
    (-> (p/let [orig (or (:file d) (some-> (get-in (store/kg) [:sources (:source-id d) :ref]) blobs/get-file))
                f (when orig (upload! orig (:name d)))
                tx (upload! (js/Blob. #js [(:text d)]) (str (:name d) ".md"))]
          (cond-> (assoc (dissoc inline :text) :text-key (:key tx))
            f (assoc :file (select-keys f [:key]))))
        (p/catch (fn [_] inline)))))

(defn- server-read!
  "Documents `docs` ({:name :text :source-id :file?}) to be read into graph
   `home` by a run on the server: put into the file store first, one after
   another (`into-store`), then the server's ESTIMATE, shown with Start /
   Cancel (`run-estimate-card`); the run starts only on Start. `lens`: how
   the file card asked it read — {:perspective :own} (what an ontology read
   describes), :auto? («Accept everything it proposes»)."
  [home docs & [lens]]
  (reset! graph home)
  (let [opts (cond-> {:locale (store/locale-for-new)}
               (:perspective lens) (assoc :perspective (:perspective lens))
               (seq (:own lens)) (assoc :own (:own lens))
               (:auto? lens) (assoc :auto true))]
    (-> (reduce (fn [acc d] (p/let [xs acc x (into-store d)] (conj xs x))) (p/resolved []) docs)
        (p/then (fn [ds] (p/let [e (session! {:op "estimate" :graph home :documents ds})]
                           (reset! run-estimate {:home home :docs ds :estimate e :opts opts}))))
        (p/catch (fn [e] (swap! msgs conj {:who :sys :text (refusal-text e)}))))))

(defn start-run!
  "The estimated read started (Start on the estimate card)."
  []
  (when-let [{:keys [home docs opts]} @run-estimate]
    (reset! run-estimate nil)
    (-> (session! (merge opts {:op "start" :graph home :title (str/join ", " (map :name docs)) :documents docs}))
        (p/then (fn [{:keys [session]}]
                  (reset! run {:session session :graph home :title (str/join ", " (map :name docs)) :state "queued"
                               :documents (count docs) :auto (boolean (:auto opts))})
                  (flush-save!)   ; a tab closed at once still finds its run again
                  ;; :session — the sitting that started it, found by its trajectory page (its «Memory used»)
                  (swap! msgs conj {:who :sys :text (t :chat/run-started {"{n}" (count docs)}) :session session})
                  (watch-run!)))
        (p/catch (fn [e] (swap! msgs conj {:who :sys :text (refusal-text e)}))))))

(defn cancel-run! [] (reset! run-estimate nil) (swap! msgs conj {:who :sys :text (t :chat/run-cancelled)}))

(defn stop-run! []
  (when-let [{:keys [session]} @run]
    (p/then (session! {:op "stop" :session session}) #(swap! run assoc :state (:state %)))))

(defn keep-run!
  "KEEP the sitting's session (or let it go): exempt from expiry, its
   decisions and findings offered to this person's next sittings."
  []
  (when-let [{:keys [session kept]} @run]
    (p/then (session! {:op "keep" :session session :kept (not kept)}) #(swap! run assoc :kept (:kept %)))))

(defn resume-run!
  "A stopped or failed run goes on from where it ended; its cards offered again when it ends."
  []
  (when-let [{:keys [session]} @run]
    (p/then (session! {:op "resume" :session session})
            (fn [s] (swap! run assoc :state (:state s) :error nil :offered? false) (watch-run!)))))

(defn refresh-sessions!
  "The person's sessions from the server (`query`: those whose title or memory has its words)."
  [& [query]]
  (-> (session! (cond-> {:op "list"} (seq query) (assoc :query query)))
      (p/then (fn [{ss :sessions}] (reset! server-sessions (vec ss)) ss))
      (p/catch (fn [_] (reset! server-sessions []) []))))

(defn load-session!
  "Server session `s` becomes the sitting's run: its graph opened, its progress
   followed, its candidates offered as cards once it has ended."
  [{:keys [session home title] :as s}]
  (let [go! (fn []
              (reset! run (assoc (select-keys s [:session :state :parts :done :candidates :title :auto :kept]) :graph home))
              (swap! msgs conj {:who :sys :text (t :chat/session-loaded {"{title}" title})})
              (watch-run!))]
    (cond
      @busy (refuse-busy!)
      (= home @store/current) (go!)
      (store/graph-on-device? home) (when (store/switch-graph! home) (go!))
      :else (p/then (sync/open-server-graph! {:id home}) (fn [_] (when (= home @store/current) (go!)))))))

(defn session-when [ms] (when ms (.toLocaleString (js/Date. ms) @i18n/locale #js {:day "numeric" :month "short" :hour "2-digit" :minute "2-digit"})))

(defn session-state-label [{:keys [state expires]}]
  (if (and (= "done" state) expires (< (- expires (js/Date.now)) (* 3 86400000)))
    (t :chat/session-expires-soon)
    (i18n/enum-label "run-state" (keyword (or state "queued")))))

(defn- attach-files!
  "Several files at once (📎 with several, or dropped): each read, kept as the
   graph's source as one file is, then read together on the server."
  [files]
  (let [home @store/current]
    (cond
      @busy (say-busy!)
      (foreign?) (refuse-claim!)
      (or (nil? home) (store/read-only? home) (nothing-open?))
      (say! (t :chat/run-needs-graph))
      :else
      (do (reset! busy true)
          (-> (p/all (for [^js f files]
                       (p/let [d (read-file f)
                               src (content-id (:text d))
                               ext (or (second (re-find #"\.([A-Za-z0-9]+)$" (:name d))) "bin")]
                         (blobs/put! (str src "." (.toLowerCase ext)) f)
                         (blobs/put! (str src ".md") (:text d))
                         (when-not (get-in (store/kg) [:sources src])
                           (store/append! (ops/add-source {:id src :title (:name d) :ref (str src "." (.toLowerCase ext))})))
                         (assoc (select-keys d [:name :pages]) :text (subs (:text d) 0 (min (count (:text d)) max-doc-chars)) :source-id src :file f))))
              (p/then (fn [docs]
                        (swap! msgs conj {:who :user :text (str/join "\n" (for [d docs] (str (t :chat/file-tag) (:name d))))})
                        (server-read! home (vec (remove blank-doc? docs)))))
              (p/catch (fn [e] (swap! msgs conj {:who :sys :text (str (t :chat/file-read-error) (ex-message e))})))
              (p/finally #(reset! busy false)))))))

;; a graph on no model yet (never written, or its model's copy on its way):
;; written on the Learning model first, read once its types are here. A big
;; document (`server-read?`) is read by a run on the server instead
(defn- data-intake! [home d text said]
  (let [go! #(if (and d (:text d) (not (:resume d)) (server-read? [d]))
               (server-read! home [d] d)
               (content-intake! home d text said))]
    (if (empty? (profile/node-types (store/profile)))
      (do (sync/start-unwritten! home)
          (when-typed! #(when (= home @store/current) (go!))))
      (go!))))

(defn- source-items
  "The topics document `src` already proposed or wrote in `kg` — the digest a
   continued reading starts from."
  [kg src]
  (vec (for [at [:concepts :proposals] c (vals (get kg at))
             :when (and (= src (:source-id c)) (not= :edge (:of c)))]
         c)))

(defn- unread-parts
  "Indexes of `parts` with `status` (:failed), or neither read nor failed."
  [parts & [status]]
  (keep-indexed (fn [i p] (when (if status (= status (:status p)) (not (#{:done :failed} (:status p)))) i)) parts))

(defn continue-reading!
  "The interrupted reading's unread parts (`failed?`: its failed ones) read
   now, into the graph it belongs to. The text is the graph's source as the
   upload stored it (`blobs`, src-….md — the same place a re-upload and the
   missing steps read it from), capped and cut into the same parts again; the
   digest starts from what the document already gave: its topics in the graph
   (data), the pile's type and relation cards (a model)."
  [failed?]
  (let [{:keys [graph source kind cuts said] :as r} @reading
        home @store/current]
    (cond
      (or (nil? r) @busy (not= graph home)) nil
      (foreign?) (refuse-claim!)
      :else
      (-> (blobs/get-text (str source ".md"))
          (p/catch (fn [_] nil))
          (p/then
           (fn [text]
             (let [text (some-> text (subs 0 (min (count text) max-doc-chars)) (doc-extent (:extent r)))
                   ps (when text (doc-parts text cuts))]
               (if (not= (count ps) (count (:parts r)))
                 (swap! msgs conj {:who :sys :text (t :chat/resume-no-text {"{name}" (:name r)})})
                 (let [ps (mapv (fn [p {:keys [status]}] (assoc p :status (if (#{:done :failed} status) status :waiting))) ps (:parts r))
                       todo (if failed? :failed :waiting)
                       d (cond-> {:name (:name r) :pages (:pages r) :source-id source :text text :extent (:extent r)}
                           (:changeset? r) (assoc :changeset? true)
                           (:perspective r) (assoc :perspective (:perspective r) :own (:own r))
                           (:auto? r) (assoc :auto? true))]
                   (swap! msgs conj {:who :act :text (str "→ " (if failed?
                                                                     (t :chat/resume-failed {"{n}" (count (unread-parts ps :failed))})
                                                                     (t :chat/resume-from {"{i}" (inc (first (unread-parts ps))) "{n}" (count ps)})))})
                   (reset! doc nil)
                   (if (= :model kind)
                     (ontology-intake! home (assoc d :resume {:parts ps :cuts cuts :todo todo
                                                              :seed (filter #(#{:type :relation} (:card %)) @cards)})
                                       nil said)
                     (data-intake! home (assoc d :resume {:parts ps :cuts cuts :todo todo :prior (source-items (store/kg) source)})
                                   nil said)))))))))))

(declare send-now!)
(defonce ^:private memory-asking (atom false))

(defn send!
  "A message (or the attached document) to the assistant. A message that
   starts with «/» is a command, run here without the model (run-command!).
   `mentions` [{:id :title}] = topics picked after «@»: the chat shows the
   text as typed, the model reads their ids too (said-with). A sitting's
   first typed turn on a graph first asks for TOPIC MEMORY (loretile.memory),
   and a later one again when it turns to a new topic (memory/again?)."
  [text & [mentions]]
  (let [home @store/current tx (str/trim (or text "")) q (or (not-empty tx) (:name @doc))]
    (if (and (seq q) (not (command? tx)) (not @busy) (not @memory-asking) (llm/ready?)
             (or (memory/needed? @msgs home) (memory/again? @msgs home q mentions)))
      (let [asked-in @sitting]
        (reset! memory-asking true)
          (-> (memory/fetch! session! home q mentions @msgs)
              ;; the SAME sitting, still on its graph: never memory for another opened meanwhile
              (p/then (fn [m] (when (and m (identical? asked-in @sitting) (= home @store/current)) (swap! msgs conj m))))
              (p/finally (fn [] (reset! memory-asking false) (send-now! text mentions)))))
      (send-now! text mentions))))

(defn- send-now!
  [text & [mentions]]
  (let [d @doc
        ;; the graph this conversation belongs to: an answer that arrives
        ;; after the author switched graphs must not land in the new one
        home @store/current
        text (str/trim (or text ""))
        said (said-with text mentions)]
    (cond
      (command? text) (run-command! text)

      ;; what runs is said, the typed words kept in the composer
      @busy (say-busy!)

      (not (or (seq text) d)) nil

      (foreign?)
      (swap! msgs conj {:who :sys :text (t :chat/cards-other-graph {"{title}" (store/graph-title @graph)})})

      ;; a document is asked about first (before the file refusal: an
      ;; ontology file is offered as a model): extract a model, add content,
      ;; add types to this graph's model — and where it is read at once (an
      ;; ontology graph, a learner's own), asked only when reading it whole
      ;; would cost more than today's budget has left (how much to read)
      ;; a changeset is read against its graph as it is: never asked about
      (and d (not (:changeset? d))
           (or (asks-first?) (and (not (ontology-file? d)) (over-budget? d))))
      (triage! home d text said)

      ;; «Build the graph by talking» begun with none open: the first answer makes the graph
      ;; the interview is about — its own, never one opened meanwhile. Its title is what others
      ;; read in the list: neutral until the ontology names it (`ontology-turn!`), never her words
      (and @onto (nil? (:graph @onto)))
      (when-let [gid (store/new-graph! (t :ui/new-graph))]
        (reset! graph gid)
        (swap! onto assoc :graph gid :untitled (t :ui/new-graph))
        (ontology-turn! gid text said))

      ;; an ontology graph takes a document as types and relations (slice 3)
      (:ontology-graph? (store/kg))
      (ontology-intake! home d text said)

      ;; no graph open (the Graphs view): a document or a command, nothing to read words into — they stay in sight
      (nil? home)
      (swap! msgs conj {:who :user :text text} {:who :sys :text (t :chat/no-graph-text {"{cmd}" "/ontology"})})

      ;; a vocabulary file belongs in an ontology graph, not among the data
      (and d (ontology-file? d))
      (do (reset! doc nil) (swap! msgs conj {:who :sys :text (t :chat/vocab-file-elsewhere)}))

      ;; the ontology interview: the answer is a turn of it, documents wait
      @onto
      (do (reset! doc nil)
          (when d (swap! msgs conj {:who :sys :text (t :chat/onto-doc-later)}))
          (when (seq text) (ontology-turn! home text said)))

      :else (data-intake! home d text said))))

(defn act!
  "A Button of an answer's surface pressed: a quiet line «→ label», and the
   A2UI action to the model as a turn — the normal send path (budget, tools);
   its answer may update the surface, show a new one or propose cards."
  [action label]
  (cond
    @busy nil
    (foreign?) (swap! msgs conj {:who :sys :text (t :chat/cards-other-graph {"{title}" (store/graph-title @graph)})})
    :else (let [home @store/current
                said (action-turn action (get @surfaces (get-in action ["action" "surfaceId"])))
                ;; the conversation before the press (the press itself is this turn)
                hist (history)]
            (swap! msgs conj {:who :act :text (str "\u2192 " label)})
            (if (:ontology-graph? (store/kg))
              (ontology-intake! home nil nil said hist)
              (content-intake! home nil nil said hist)))))

;; --- the drafting bench: the model drafts exercises, the runtime judges -------
;; wiki/Exercises.md «The bench». Every draft must pass the AUTHOR's gate
;; (ex/check-solution!) and must REJECT each plausible wrong answer the model
;; offered with it; only survivors reach the author, as cards. The author
;; still accepts — executed is not the same as pedagogically sound.

(defn- exercises-system [rt seed]
  (str
   ;; i18n-ignore
   "Ты помощник автора курса. Предложи 3 упражнения с запуском кода по теме ниже." "\n"
   (if (= :pglite rt)
     (str
      ;; i18n-ignore
      "Язык: SQL (PostgreSQL). Решение — один запрос SELECT. Проверка check = \"rows\": сравниваются строки результата;" "\n"
      ;; i18n-ignore
      "ordered = true, только если задача требует порядок." "\n"
      (if (seq seed)
        ;; i18n-ignore
        (str "Данные уже заданы, пиши запросы к ним и поле setup оставь пустым:\n" seed "\n")
        ;; i18n-ignore
        "В setup создай небольшие таблицы и данные (create table …; insert …).\n"))
     (str
      ;; i18n-ignore
      "Язык: Python (только стандартная библиотека). Проверка check: \"output\" — сравнивается то, что печатает код," "\n"
      ;; i18n-ignore
      "или \"assert\" — скрытые проверки в поле test (строки assert …), ученик их не видит." "\n"
      ;; i18n-ignore
      "setup — необязательная подготовка (данные), выполняется перед кодом ученика." "\n"))
   ;; i18n-ignore
   "К каждому упражнению дай 1–2 правдоподобных НЕВЕРНЫХ ответа ученика в wrong — типичные ошибки темы." "\n"
   ;; the learners read the stems: the GRAPH's language, not the author's interface
   ;; i18n-ignore
   "Условия (stem) и всё, что видит ученик, пиши на языке: " (store/locale-for-new) "\n"
   ;; i18n-ignore
   "Отвечай ТОЛЬКО валидным JSON без markdown:" "\n"
   "{\"exercises\":[{\"stem\":\"…\",\"setup\":\"…\",\"solution\":\"…\",\"check\":\"output|assert|rows\",\"test\":\"…\",\"ordered\":false,\"wrong\":[\"…\"]}]}"
   (answer-language)))

(defn- topic-brief [kg cid]
  (let [c (get-in kg [:concepts cid])]
    ;; i18n-ignore — the topic as framed for the model, not shown
    (str "Тема: " (:title c) "\nОпределение: " (:definition c)
         (when-let [os (seq (fold/concept-objects kg cid))]
           ;; i18n-ignore
           (str "\nМатериалы:\n" (str/join "\n" (map #(str "- " (fold/plain-text (:text %))) os)))))))

(defn- draft->spec
  "The model's draft as an exercise spec. A graph's SQL seed is the ENGINE's
   to keep: whatever setup the model wrote, the seed wins."
  [rt seed d]
  (let [chk (keyword (or (:check d) ""))]
    (if (= :pglite rt)
      {:runtime :pglite :check :rows :stem (:stem d) :solution (:solution d)
       :setup (if (seq seed) seed (or (:setup d) "")) :ordered? (boolean (:ordered d))}
      (cond-> {:runtime :python :check (if (= :assert chk) :assert :output)
               :stem (:stem d) :setup (or (:setup d) "") :solution (:solution d)}
        (= :assert chk) (assoc :test (or (:test d) ""))))))

(defn- judge
  "Promise of {:spec :rejected n} for a survivor or {:dropped err}."
  [spec wrongs]
  (p/let [gate (ex/check-solution! spec)]
    (if (:error gate)
      {:dropped gate :spec spec}
      (p/let [verdicts (p/all (map #(ex/grade! spec %) wrongs))]
        (if-let [passed (some (fn [[w v]] (when (:correct? v) w)) (map vector wrongs verdicts))]
          {:dropped {:error :accepts-wrong :message passed} :spec spec}
          {:spec (cond-> spec (:schema gate) (assoc :schema (:schema gate)))
           :rejected (count wrongs)})))))

(defn draft-exercises!
  "Ask for exercises on one topic, judge every draft in the runtime, and
   lay the survivors out as cards. One model call per click."
  [cid rt]
  (let [home @store/current
        kg (store/kg)
        seed (when (= :pglite rt) (ex/graph-setup kg :pglite cid))
        title (get-in kg [:concepts cid :title])]
    (cond
      @busy nil
      (foreign?) (refuse-claim!)
      :else
      (do
      (when (empty? @cards) (reset! decided 0))
      (reset! graph home)
      (reset! busy true)
      (swap! msgs conj {:who :user :text (t :chat/draft-exercises-request {"{title}" title})})
      (-> (p/let [raw (llm/chat! (exercises-system rt seed) (topic-brief kg cid) {:task :course})
                  drafts (vec (:exercises (parse-reply raw)))
                  judged (reduce (fn [acc d]
                                   (p/let [done acc
                                           r (judge (draft->spec rt seed d) (vec (map str (:wrong d))))]
                                     (conj done r)))
                                 (p/resolved []) drafts)]
            (if-not (store/append-to? home)
              (p/rejected (ex-info "wrong graph" {:wrong-graph true}))
              (let [kept (remove :dropped judged)]
                (swap! cards into (for [{:keys [spec rejected]} kept]
                                    {:card :exercise
                                     :data {:id (str "x-" (random-uuid)) :concept cid :spec spec :rejected rejected}}))
                (swap! msgs conj {:who :llm :text (t :chat/exercises-result {"{n}" (count judged) "{k}" (count kept)})})
                (doseq [{:keys [dropped spec]} judged :when dropped]
                  (swap! msgs conj {:who :sys :text (str (t :chat/exercise-dropped {"{stem}" (:stem spec)})
                                                         (ex/error-text dropped))})))))
          (p/catch (fn [e]
                     (swap! msgs conj {:who :sys :text (if (:wrong-graph (ex-data e))
                                                         (t :chat/wrong-graph)
                                                         (str (t :chat/error-prefix) (ex-message e)))})))
          (p/finally #(reset! busy false)))))))

;; --- card actions -----------------------------------------------------------

(defn- drop-card! [c] (swap! cards (fn [cs] (vec (remove #(= % c) cs)))))

(defn resolve-card! [c]
  (drop-card! c)
  (swap! decided inc))

(declare refuse-foreign!)

(defn version-answer!
  "The upload IS a new version of `old` (yes) — or a separate document (no).
   Yes: the topics written from the old version are sorted by the passage
   each quotes (`fold/sort-by-quote`, the old text from the blob store, the
   new from the attachment): a topic whose quote CHANGED gets its card first,
   «the meaning changed» suggested and the old quote shown; the topics whose
   quote is still there share one card («just corrections», all at once, or
   one by one); a topic with no quote to check gets its own card as before.
   Change test 2026-10-23: 207 topics flagged where 5 had changed."
  [c yes?]
  (let [{:keys [new candidates pick]} (:data c)
        old (or pick (ffirst candidates))
        old-title (some (fn [[id title]] (when (= id old) title)) candidates)
        new-text (when (= new (:source-id @doc)) (:text @doc))]
    (resolve-card! c)
    ;; a separate document: on to its next step, as any file attached
    (when (and (not yes?) new-text) (send! ""))
    (when yes?
      (let [topics (grounded-topics (store/kg) old)]
        (if (empty? topics)
          (swap! msgs conj {:who :sys :text (t :chat/reversion-none {"{old}" old-title})})
          (p/let [old-text (p/catch (blobs/get-text (str old ".md")) (fn [_] nil))]
            (let [kg (store/kg)
                  {:keys [changed kept unchecked]} (fold/sort-by-quote kg topics old-text new-text)
                  card (fn [cid & [changed?]]
                         {:card :reversion :data (cond-> {:id (str "r-" old "-" cid) :source old :new new :concept cid}
                                                   changed? (assoc :changed? true :quote (get-in kg [:concepts cid :evidence])))})]
              (swap! cards into (concat (map #(card % true) changed)
                                        (when (seq kept)
                                          [{:card :reversion-kept :data {:id (str "rk-" old) :source old :new new :concepts (vec kept)}}])
                                        (map card unchecked)))
              (swap! msgs conj {:who :sys :text (i18n/tk (fold/graph-kind kg) :chat/reversion-sorted {"{n}" (count topics) "{old}" old-title
                                                                          "{c}" (count changed) "{k}" (count kept)
                                                                          "{u}" (count unchecked)})}))))))))

(defn reversion-answer!
  "Per topic: :patch (the meaning held) or :material (it changed — the
   topic's material from the old version goes stale; pinned learners keep
   the published version until the next cut)."
  [c change]
  (if (foreign?)
    (refuse-foreign!)
    (let [{:keys [source concept]} (:data c)]
      (store/after! (store/append! (ops/update-source source change [concept]))
                    #(when-not %
                       (resolve-card! c)
                       ;; stale is not a dead end: say what clears it
                       (when (= :material change)
                         (swap! msgs conj {:who :sys :text (t :chat/reversion-next {"{title}" (get-in (store/kg) [:concepts concept :title] concept)})})))))))

(defn kept-answer!
  "The topics whose quoted passage is still in the new version: all marked
   «just corrections» in one event, or laid out one card each."
  [c split?]
  (if (foreign?)
    (refuse-foreign!)
    (let [{:keys [source new concepts]} (:data c)]
      (if split?
        (do (drop-card! c)
            (swap! cards into (for [cid concepts] {:card :reversion :data {:id (str "r-" source "-" cid) :source source :new new :concept cid}})))
        (store/after! (store/append! (ops/update-source source :patch concepts))
                      #(when-not % (resolve-card! c)))))))

(defn pick-version! [c old]
  (swap! cards (fn [cs] (mapv #(if (= % c) (assoc-in % [:data :pick] old) %) cs))))

;; --- build a course from the learner's own material (Assistant design #4) ----
;; A course needs, per target, 1 object + 3 questions AT ONE level. The intake
;; drafts topics and material; nothing drafted choice questions — this does.
;; Then one step assembles the course from every ready topic and starts it.

(defn- topic-level
  "The level a topic's material is written at — its questions and its course
   target take the same level, so readiness lines up."
  [kg cid locale]
  (or (some #(when (= locale (:locale %)) (:level %)) (fold/concept-objects kg cid)) :novice))

(defn questions-needed
  "Topics with material in this language but fewer than 3 questions at its level."
  [kg locale]
  (->> (keys (:concepts kg)) sort
       (filter (fn [cid] (and (some #(= locale (:locale %)) (fold/concept-objects kg cid))
                              (let [lvl (topic-level kg cid locale)]
                                (< (count (filter #(and (= lvl (:level %)) (= locale (:locale %))) (fold/concept-items kg cid))) 3)))))
       vec))

(defn ready-topics [kg locale]
  (->> (keys (:concepts kg)) sort
       (filter #(fold/publishable-at? kg % (topic-level kg % locale) locale)) vec))

(defn- questions-system []
  (str
   ;; i18n-ignore
   "Ты помощник автора курса. Для каждой темы ниже составь 3 проверочных вопроса с одним верным ответом." "\n"
   ;; i18n-ignore
   "3–4 варианта, неверные — правдоподобные ошибки по теме (не очевидная чепуха); вопрос проверяет понимание, а не память на слова." "\n"
   ;; i18n-ignore
   "Опирайся только на определение и материалы темы. Пиши на языке: " (store/locale-for-new) "." "\n"
   ;; i18n-ignore
   "Отвечай ТОЛЬКО валидным JSON без markdown: {\"questions\":[{\"concept\":\"id\",\"stem\":\"…\",\"options\":[\"…\"],\"key\":0}]}"))

(defn- valid-question?
  "Shape only — a choice question is checked by its structure, not run:
   a topic it was asked about, a stem, 3–4 distinct options, a key that points at one."
  [asked {:keys [concept stem options key]}]
  (and (asked concept) (seq (str/trim (str stem)))
       (sequential? options) (<= 3 (count options) 4)
       (every? #(seq (str/trim (str %))) options)
       (= (count options) (count (distinct (map #(str/lower-case (str/trim (str %))) options))))
       (int? key) (< -1 key (count options))))

(def ^:private question-batch
  ;; topics per reply: 3 questions × 4 topics stays far under the 4096-token
  ;; reply cap — one reply for a whole document was cut off past ~10 topics
  4)

(defn- draft-batch!
  "One batch of topics → promise of [good bad]; its cards are laid out at once."
  [kg locale cids]
  (p/let [raw (llm/chat! (questions-system)
                         (str/join "\n\n" (for [cid cids :let [c (get-in kg [:concepts cid])]]
                                            ;; i18n-ignore
                                            (str "Тема " cid ": " (:title c) "\nОпределение: " (:definition c)
                                                 ;; i18n-ignore
                                                 "\nМатериалы: " (str/join " | " (map #(fold/plain-text (:text %)) (fold/concept-objects kg cid))))))
                         {:task :course})
          qs (vec (:questions (parse-reply raw)))
          good (filter #(valid-question? (set cids) %) qs)]
    (swap! cards into (for [q good]
                        {:card :item-draft
                         :data (assoc (select-keys q [:concept :stem :options :key])
                                      :id (str "q-" (random-uuid)) :level (topic-level kg (:concept q) locale))}))
    [(count good) (- (count qs) (count good))]))

(defn draft-questions!
  "Draft 3 choice questions per topic in `cids`, `question-batch` topics per
   reply, one reply after another; malformed ones are dropped and counted; a
   failed batch costs its own topics only. The rest arrive as cards for the
   author — or, in a personal graph, the learner — to accept."
  [cids]
  (let [kg (store/kg) locale (store/locale-for-new)
        batches (vec (partition-all question-batch cids))
        n (count batches)]
    (cond
      (or (empty? cids) @busy) nil
      (foreign?) (refuse-foreign!)
      :else
      (do
        (reset! busy true)
        (reset! stop? false)
        (-> ((fn run [i good bad]
               (if (or (= i n) @stop?)
                 (p/resolved [good bad])
                 (do (reset! progress {:i i :n n :step :questions})
                     ;; p/do: a throw before its promise is that batch's error, busy cleared
                     (-> (p/do (draft-batch! kg locale (nth batches i)))
                         (p/then (fn [[g b]] (run (inc i) (+ good g) (+ bad b))))
                         (p/catch (fn [e]
                                    (swap! msgs conj {:who :sys :text (str (when (> n 1) (str (t :chat/part-n {"{i}" (inc i) "{n}" n}) " — "))
                                                                           (t :chat/error-prefix) (ex-message e))})
                                    (run (inc i) good bad)))))))
             0 0 0)
            (p/then (fn [[good bad]]
                      (swap! msgs conj {:who :sys :text (t :chat/questions-drafted {"{n}" good "{bad}" bad})})))
            (p/finally #(do (reset! busy false) (reset! progress nil))))))))

(defn accept-question! [c]
  (if (foreign?)
    (refuse-foreign!)
    (let [{:keys [concept level stem options key]} (:data c)
          id (str "i-" (random-uuid))]
      (if-not (get-in (store/kg) [:concepts concept])
        ;; its topic was discarded since: a question for nothing
        (swap! msgs conj {:who :sys :text (t :chat/question-topic-gone)})
        (store/after! (store/append! (ops/add-item {:id id :primary-concept-id concept :level level :kind :single-choice
                                                    :locale (store/locale-for-new)
                                                    :origin (if (store/personal?) :generated :drafted)
                                                    :spec {:stem stem :options (vec options) :key key}}
                                                   :active))
                      #(when-not % (resolve-card! c)))))))

(defn add-build-card!
  "The guided path's next step, kept at the end of the pile until the course exists."
  [goal]
  (swap! cards (fn [cs] (conj (vec (remove #(= :build-next (:card %)) cs))
                              {:card :build-next :data {:id "build-next" :goal goal}}))))

(defn compose-course!
  "Every ready topic becomes a target at its material's level; the course is
   published in this graph and the learner is taken to it."
  [c]
  (let [kg (store/kg) locale (store/locale-for-new)
        goal (str/trim (str (get-in c [:data :goal])))
        ready (ready-topics kg locale)
        id (str "c-" (.toString (js/Date.now) 36))]
    (cond
      (foreign?) (refuse-foreign!)
      (seq ready)
      (store/after! (store/append! (ops/publish-course {:id id :title (if (seq goal) goal (t :chat/build-default-title))
                                                        :targets (mapv (fn [cid] [cid (topic-level kg cid locale)]) ready)
                                                        :locale locale :pass-threshold 80}))
                    #(when-not %
                       (resolve-card! c)
                       (set! js/location.hash (str "#/learn/" id)))))))

(defn toggle-draft!
  "Tick/untick a draft or question riding on a topic card."
  [c k j]
  (swap! cards (fn [cs] (mapv #(if (= % c) (update-in % [k j :on?] not) %) cs))))

(defn- refuse-foreign! []
  (swap! msgs conj {:who :sys :text (t :chat/cards-other-graph {"{title}" (store/graph-title @graph)})}))

(defn- object-event [data]
  (ops/add-object
   (cond-> {:id (str "o-" (random-uuid))
                    :concept-id (:concept data)
                    :kind (keyword (or (:kind data) "explanation"))
                    :level (keyword (or (:level data) "apprentice"))
                    :locale (store/locale-for-new)
                    ;; a curator's accept makes a draft `drafted`; a learner's
                    ;; own graph has no curator — `generated` (ruling 2026-10-02)
                    :origin (if (store/personal?) :generated :drafted)
                    :text (:text data)}
             (:source-id data) (assoc :grounded-in (:source-id data)))))

(defn- start-on!
  "A conversation the assistant starts in graph `gid` on node `nid` — on the
   graph itself when that node is not in it (not yet accepted, or none
   named). `opts` as conv/start! (a `key` starts it once). A promise of it."
  [gid nid text opts]
  (let [opts (assoc opts :ai true)
        on-graph #(conv/start! gid {:kind "graph"} text opts)]
    (cond
      ;; asked first: a node not in the graph (a held proposal) goes on the graph — no refused request
      (and (seq nid) (get-in (store/kg) [:concepts nid])) (conv/start! gid {:kind "node" :id nid} text opts)
      ;; a window of a big graph may not hold it: the server tells
      (and (seq nid) (store/windowed?))
      (p/catch (conv/start! gid {:kind "node" :id nid} text opts)
               (fn [e] (if (= 400 (:status (ex-data e))) (on-graph) (p/rejected e))))
      :else (on-graph))))

(defn- question-asked!
  "A question the reading could not settle (2026-12-16: a question is a
   conversation): an open conversation on its node (on the graph while the
   node is not in it), the assistant's words, the passage it came from
   (`evidence`, else its topic's) as the source — kept by the person; the
   same question again never starts a second (its key). A promise of nil, or
   of the refusal (an error map)."
  [data & [evidence]]
  (-> (start-on! @store/current (:concept data) (:question data)
                 {:source (or (not-empty (:evidence data)) evidence)
                  :key (str "q:" (:concept data) ":" (str/lower-case (str/trim (str (:question data)))))})
      (p/then (constantly nil))
      (p/catch (fn [e] {:error :conversation :detail (ex-message e)}))))

;; --- what a reading in auto mode holds back starts a conversation -----------------
;; «Accept everything it proposes» does not wait for a person (owner 2026-12-16:
;; «the AI can start a conversation when it has questions about the document
;; which is running in auto mode»): what it is unsure about stays as a card AND
;; is put to colleagues at once; deciding the card later closes it.

(declare rel-label)

(defn- held-key
  "What a held card's conversation is started under (once, `key`)."
  [{:keys [card data]}]
  (str "held:" (name card) ":" (if (#{:concept :type} card)
                                 (:id data)
                                 (str (:id data) ":" (:from data) ":" (some-> (:type data) name) ":" (:to data)))))

(defn- held-words
  "What an unsure card proposes, in words: «node «X»», «link A —rel→ B» …"
  [kg {:keys [card data]}]
  (let [title #(or (get-in kg [:concepts % :title])
                   (some (fn [c] (when (and (= :concept (:card c)) (= % (get-in c [:data :id]))) (get-in c [:data :title]))) @cards)
                   %)]
    (case card
      :edge (t :chat/held-link {"{link}" (str (title (:from data)) " —" (rel-label (keyword (or (:type data) (default-relation)))) "→ " (title (:to data)))})
      :relation (t :chat/held-link {"{link}" (str (:from-title data) " —" (:label data) "→ " (:to-title data))})
      :type (t :chat/held-type {"{title}" (:title data)})
      (t :chat/held-node {"{title}" (:title data)}))))

(defn- held-card
  "A held node or link as the conversation card it starts with (the same
   kinds as the assistant's fix cards) — so a colleague decides it in the
   conversation itself; nil for a type or relation of a model (decided in
   the reader's pile). Like every conversation card, it carries the base it
   was made on (`conv-apply!`)."
  [{:keys [card data]}]
  (let [why (unsure-of data)]
    (some-> (case card
              :concept (cond-> {:id "k1" :kind "node" :node (str (:id data)) :title (str (:title data)) :definition (str (:definition data "")) :why why}
                         (or (:type data) (:kind data)) (assoc :type (name (or (:type data) (:kind data))))
                         (map? (:properties data)) (assoc :properties (typing/json-props (:properties data))))
              :edge {:id "k1" :kind "link" :from (str (:from data)) :to (str (:to data)) :why why
                     :type (name (or (:type data) (default-relation)))}
              nil)
            (assoc :base (store/seed-head @store/current)))))

(defn- held-conversations!
  "A reading in auto mode: the cards just added (`fresh`) that it holds back
   as UNSURE each start a conversation — a node on itself (on the graph while
   it is a proposal), a link on its from-node, a type or relation of a model
   on the model graph — the assistant's words: what it proposed, why it is
   unsure, the passage as the source, a node's or link's card on it
   (`held-card`: anyone decides it there; either place resolves both); and
   the questions riding on topic cards still in the pile (held, refused)
   start theirs at once, on the graph, and leave the card. Each once
   (`key`). A promise."
  [fresh]
  (let [gid @store/current kg (store/kg)
        unsure (filter #(and (#{:concept :edge :type :relation} (:card %)) (unsure-of (:data %))) fresh)
        still (fn [c] (some #(when (and (= :concept (:card %)) (= (get-in % [:data :id]) (get-in c [:data :id]))) %) @cards))
        held-qs (for [c fresh :when (= :concept (:card c)) :let [cur (still c)] :when cur q (filter :on? (:questions cur))]
                  [q (:evidence (:data cur))])
        ids (set (keep #(when (= :concept (:card %)) (get-in % [:data :id])) fresh))]
    (when (seq held-qs)
      (swap! cards (fn [cs] (mapv #(if (and (= :concept (:card %)) (ids (get-in % [:data :id])) (seq (:questions %))) (assoc % :questions []) %) cs))))
    (p/all (concat
            (for [{:keys [card data] :as c} unsure]
              (-> (start-on! gid (case card :concept (:id data) :edge (:from data) nil)
                             (t :chat/held-conv {"{what}" (held-words kg c) "{why}" (unsure-of data)})
                             (cond-> {:source (not-empty (str (:evidence data))) :key (held-key c)}
                               (held-card c) (assoc :cards [(held-card c)])))
                  (p/catch (fn [_] nil))))
            (for [[q evidence] held-qs] (question-asked! q evidence))))))

(defn- held-settled!
  "A card held back as unsure decided by the person: the conversation a
   reading in auto mode started about it gets the note — «Accepted by Anna»,
   «Discarded by Anna» — and is resolved."
  [c accepted?]
  (when (unsure-of (:data c))
    (let [gid @store/current k (held-key c)
          who (or (not-empty (str/trim (str (:name @store/author)))) (:id @store/author))]
      (-> (p/let [_ (when (nil? (get @conv/lists gid)) (conv/refresh! gid))]
            (when-let [cv (some #(when (and (= "open" (:status %)) (= k (:key (first (:messages %))))) %)
                                (:conversations (get @conv/lists gid)))]
              (conv/resolve! gid (:id cv) (t (if accepted? :chat/held-accepted :chat/held-discarded) {"{name}" who}))))
          (p/catch (fn [_] nil))))))

(declare accept-card! say!)

(defn- held-open-card
  "The conversation held card `c` started and its card there, still
   undecided: [conversation message card], or nil — asked of the server again."
  [gid c]
  (p/let [_ (conv/refresh! gid)]
    (let [k (held-key c)]
      (some (fn [cv] (let [m (first (:messages cv)) x (first (:cards m))]
                       (when (and (= k (:key m)) x (nil? (:status x))) [cv m x])))
            (:conversations (get @conv/lists gid))))))

(defn- held-first!
  "Card `c` decided in the pile (`status`): when it is held back as unsure
   and its conversation offers it too, that card is CLAIMED there first
   (conv/claim!) — so the pile and the conversation never both write it.
   Then `write!` (a promise of err); a refused accept gives the claim back.
   Decided in the conversation already: the pile card goes, nothing is
   written, the chat says who (the words are the err)."
  [c status write!]
  (if-not (unsure-of (:data c))
    (write!)
    (let [gid @store/current]
      (p/let [[cv m x] (p/catch (held-open-card gid c) (fn [_] nil))
              claimed (when x
                        (-> (conv/claim! gid (:id cv) (:id m) x status nil)
                            (p/then (constantly :ok))
                            (p/catch (fn [e] (if (:taken (ex-data e)) (ex-message e) :ok)))))]
        (if (string? claimed)
          (do (drop-card! c) (say! claimed) claimed)
          (p/let [err (write!)]
            (when (and err x (= "accepted" status))
              (p/catch (conv/release! gid (:id cv) (:id m) x nil) (fn [_] nil)))
            err))))))

;; what stands in a typed node card's form and was not taken: {node id {field words}} — beside
;; the pile, never in it (the pile is kept with its sitting, the words go with the form)
(defonce ^:private typed-over (r/atom {}))

(defn- unread?
  "Does card `c`'s form show a text its field did not take? Accepting would store the older value."
  [c]
  (boolean (and (= :concept (:card c)) (some some? (vals (get @typed-over (get-in c [:data :id])))))))

(defn accept! [{:keys [card data] :as c}]
  (cond
    (foreign?) (refuse-foreign!)
    (unread? c) {:error :typed-wrong}   ; its field says why, in red
    ;; an example's original takes no write: the card waits for a copy (issue #5)
    (and (not= :question card) (store/read-only? @store/current)) (offer-copy! {:accept c})
    ;; what an ontology's card writes depends on what the ontology holds NOW — and on
    ;; the pile: a card decided meanwhile writes nothing
    (#{:type :relation} card) (held-first! c "accepted" #(as-held! @store/current (fn [] (when (some #{c} @cards) (accept-card! c)))))
    ;; ONE unit of work: a topic and its ticked material and questions reach
    ;; the server as one batch (store/as-one!)
    :else (held-first! c "accepted" #(store/as-one! (fn [] (accept-card! c))))))

(defn- card-event
  "The change accepting card `c` writes, as the graph and the pile stand now
   (a merge file's item: its first); nil for a question — a conversation."
  [{:keys [card data ev] :as c}]
  (case card
    ;; a type card brings the pending cards it depends on (interfaces, value types)
    (:type :relation) (vocab-event c (store/kg) (needed c @cards))
    ;; a drafted exercise: the runtime judged it, the author accepts it
    :exercise (ops/add-item {:id (str "i-" (random-uuid)) :primary-concept-id (:concept data)
                             :level :apprentice :kind :exercise :locale (store/locale-for-new)
                             :origin (if (store/personal?) :generated :drafted) :spec (:spec data)}
                            :active)
    ;; a card that carries `:ev` has its event made already (a changeset, an
    ;; edit the chat proposed): appended verbatim, its ids and actor kept
    (or ev
        (case card
          :concept (ops/accept-node (concept-payload data))
          :edge (ops/accept-edge
                 (cond-> {:from (:from data) :to (:to data)
                          :type (keyword (or (:type data) (default-relation)))
                          :provenance :llm-drafted
                          :justification (:why data)}
                   ;; the card said «inference, not a quote» — so does the graph
                   (false? (:stated data)) (assoc :inferred? true)))
          :object (object-event data)
          nil))))

(defn- accept-card! [{:keys [card data] :as c}]
  (let [;; a refusal is the card's to say (`card-with-why`), never the banner's too
        put! (fn [e] (store/append! e {:quiet some?}))
        err
        (case card
          :question (question-asked! data)
          ;; the merge file's item, then made active (a refusal stops at the first)
          :item (store/after! (put! (card-event c)) #(or % (put! (ops/item-status (:id data) :active))))
          (:type :relation) (let [deps (needed c @cards) apart (not-linked (conj deps c) (store/kg))]
                              ;; no change: the ontology lacks nothing of it — decided, and never said to be added
                              (store/after! (if-let [e (card-event c)] (put! e) ::nothing)
                                            (fn [err]
                                              (when-not (:error err)
                                                (doseq [text apart] (swap! msgs conj {:who :sys :text text}))
                                                (run! #(do (resolve-card! %) (decided-as! % :accepted) (held-settled! % true) (decided-back! % "accepted")) deps))
                                              err)))
          ;; (a change made against an older graph, `based`: refused, the card asks for a second look, `stale?`)
          (put! (card-event c)))]
    ;; the topic's ticked drafts go in with it, in the same batch, judged by the
    ;; server after the topic; its ticked questions become conversations on it once it is stored
    (when (= :concept card)
      (doseq [o (:objects c) :when (:on? o)] (store/append! (or (:ev o) (object-event o))))
      (when-let [qs (seq (filter :on? (:questions c)))]
        (store/after! err (fn [e] (when-not e (doseq [q qs] (question-asked! q (:evidence data))))))))
    (store/after! err
                  (fn [err]
                    (if (:error err)
                      ;; the guard said no (a loop, a misfit…): the card says why on itself, in its
                      ;; place (the pile shows five beside it, `cards-panel`); not accepted for want
                      ;; of a connection it is as it was, the banner says that
                      (do (when-not (#{:server-unreachable :signed-out} (:error err))
                            (swap! cards (fn [cs] (mapv #(if (= % c) (assoc c :refused err) %) cs))))
                          err)
                      (do (when err (nothing-added! (or (if (= :type card) (get-in (store/kg) [:concepts (:id data) :title]) (:label (relation-of (store/kg) (:id data))))
                                                        (:title data) (:label data))))
                          (resolve-card! c) (decided-as! c (if err :decided :accepted)) (held-settled! c true) (decided-back! c "accepted")
                          ;; ::nothing — accepted, nothing written: no count takes it for something done
                          err))))))

(defn accept-all!
  "Accept these cards one by one, each through the guard (a refusal stays
   as a refused card) — the author's one tap for a kind they trust."
  [cs]
  ;; a refused card is retried by its own button, not by «accept all» again
  (doseq [c cs :when (not (:refused c))] (accept! c)))

(defn- stuck?
  "Was card `c` refused, and would the graph as it stands refuse what Accept
   would write now (`card-event`: with the pile's cards it needs as they are)?
   Then accepting cannot work: no Accept, until the graph, the pile or the
   card's own fields change. ponytail: asks the browser's guard — what only
   the server judges (a taken name, a raw personal value, which it vaults
   before it judges) and a big graph's window keep Accept."
  [c]
  (when (and (:refused c) (not (foreign?)) (not (store/windowed?)))
    (when-let [pr (some-> (card-event c) store/problem-of)]
      (not= :personal-not-vaulted (:error pr)))))

(defn- accept-btn
  "A card's Accept, absent where it cannot work (`stuck?`)."
  [c & [{:keys [class words]}]]
  (when-not (stuck? c)
    [final/button :button.primary {:class class :disabled (foreign?)
                      ;; the field in hand first: it changes the card, so the card as it is then
                      :on-click #(do (fields/commit-typed!)
                                     (accept! (or (some (fn [x] (when (and (= :concept (:card c) (:card x)) (= (get-in c [:data :id]) (get-in x [:data :id]))) x)) @cards) c)))}
     (t (or words :chat/accept))]))

(declare reviewable?)

(def ^:private pinned?
  "The guided steps pinned above the pile — never a proposal to accept."
  (comp #{:build-next :profile-next :missing-steps :triage :type-draft :relation-draft :derive-next :model-check :read-only} :card))

(defn- bare-ends
  "A relation card's ends neither in the graph nor a pending type card: it
   cannot be accepted until they are (the guard refuses an edge with no end;
   `vocab-ops` never makes one up)."
  [kg {:keys [card data]}]
  (when (= :relation card)
    (let [pending (set (keep #(when (= :type (:card %)) (get-in % [:data :id])) @cards))]
      (seq (distinct (remove #(or (get-in kg [:concepts %]) (pending %)) [(:from data) (:to data)]))))))

(defn- brings-unsure?
  "A type or relation card whose accept would bring along a pending type
   card the model is unsure about (`needed`: an interface or value type it
   needs, a relation's end not in the graph yet — and what THAT needs, so a
   relation to a type held behind an unsure interface is held too)."
  [kg {:keys [card] :as c}]
  (when (#{:type :relation} card)
    (let [unsure (set (keep #(when (and (= :type (:card %)) (unsure-of (:data %))) (get-in % [:data :id])) @cards))]
      (when (seq unsure)
        (some #(unsure (get-in % [:data :id])) (needed c @cards))))))

(defn- flagged?
  "A card the author must look at — a possible duplicate, an answer the
   model itself calls an inference, one it says it is unsure about (or that
   would bring such a one along) — is never accepted in bulk (Denis
   2026-12-16: «Any uncertainty — show a card»)."
  [kg c]
  (or (false? (get-in c [:data :stated]))
      (some? (unsure-of (:data c)))
      (and (= :concept (:card c)) (fold/near-duplicate kg (:data c)))
      (brings-unsure? kg c)
      ;; an undeclared end: never accepted (no stub type is written for it)
      (bare-ends kg c)))

(defn- auto-rank
  "The order a reading's cards are accepted in by themselves — what is named
   exists first: value types, interfaces, types, nodes, their material and
   questions, then relations and links. nil: never accepted by itself (an
   action, a change, a guided step)."
  [{:keys [card data]}]
  (case card
    :type (case (:kind data) :value-type 0 :interface 1 2)
    :concept 3
    (:object :question) 4
    (:relation :edge) 5
    nil))

(defn- ends-wait
  "A relation card's ends not in the graph yet — the type cards it waits for."
  [kg {:keys [card data]}]
  (when (= :relation card)
    (seq (distinct (remove #(get-in kg [:concepts %]) [(:from data) (:to data)])))))

(defn- left-count "The pile's undecided proposals." []
  (count (remove pinned? @cards)))

(defn- auto-tally
  "«Accepted N, left M» — and how many of those left changed since they were
   proposed (`stale?`): the person looks at them again."
  [accepted]
  (let [k (count (filter stale? @cards))]
    (str (t :chat/auto-tally {"{n}" (or accepted 0) "{m}" (left-count)})
         (when (pos? k) (str " " (t :chat/auto-tally-stale {"{k}" k}))))))

(defn- with-tally
  "A reading's closing words, and — when it accepted by itself (`d`'s
   :auto?) — «Accepted N, left M»."
  [d accepted text]
  (if (:auto? d)
    (str text (when (seq text) "\n\n") (auto-tally accepted))
    text))

(declare auto-accepted!)

(defn- auto-accept!
  "«Accept everything it proposes» (the file card's choice, 2026-12-15): the
   cards a part of the reading just added (`fresh`), accepted one by one
   through `accept!` — the guard judges each, dependencies first
   (`auto-rank`); a link waits until its nodes are in, so it goes last. A
   refused one stays as a card with why; a possible
   duplicate or an inference stays for the author (`flagged?`); a card
   waiting for its type or relation stays. Nothing is marked reviewed: what
   went in by itself shows under «Not reviewed». Stops when the graph
   changes. What it holds back as unsure, and the questions it raised, are
   put to colleagues as conversations at once (`held-conversations!`).
   Promise of how many were accepted."
  [home fresh]
  (p/let [n (auto-accepted! home fresh)
          _ (when (and (= home @store/current) (not (foreign?))) (held-conversations! fresh))]
    n))

(defn- auto-accepted!
  "`auto-accept!`'s accepting, one card at a time."
  [home fresh]
  (reduce (fn [pr c]
            (p/then pr (fn [n]
                         (if (and (= home @store/current) (not (foreign?))
                                  (some #(= % c) @cards) (reviewable? (store/kg) c) (not (flagged? (store/kg) c))
                                  ;; the types went first: an end still missing was held or refused —
                                  ;; the relation waits for it (`ends-wait`), never writes it bare
                                  (not (ends-wait (store/kg) c)))
                           (p/then (p/do (accept! c))
                                   (fn [err]
                                     (if err
                                       n
                                       (do (when (:accepted @progress) (swap! progress update :accepted inc))
                                           (inc n)))))
                           n))))
          (p/resolved 0)
          (sort-by auto-rank (filter auto-rank fresh))))

(declare discard-card!)

(defn discard! [c]
  (if (foreign?)
    (refuse-foreign!)
    (held-first! c "discarded" #(discard-card! c))))

(defn- discard-card! [{:keys [card data] :as c}]
  (do
      (when (and (= :concept card) (not (:no-proposal c)))
        (store/append! (ops/discard-node (:id data)))
        ;; its link cards can never be accepted now — they go with it
        (swap! cards (fn [cs] (vec (remove #(and (= :edge (:card %))
                                                 (#{(get-in % [:data :from]) (get-in % [:data :to])} (:id data)))
                                           cs)))))
      (when (and (= :edge card) (not (:no-proposal c)))
        (store/append! (ops/discard-edge {:from (:from data) :to (:to data)
                                          ;; the default the proposal was written with, or the
                                          ;; discard misses it and the ghost edge stays
                                          :type (keyword (or (:type data) (default-relation)))})))
      (resolve-card! c)
      (decided-as! c :rejected)
      (held-settled! c false)
      (decided-back! c "rejected")
      nil))

(defn discard-all! [] (doseq [c @cards] (discard! c)))

;; a held card decided in its conversation — by anyone, here or elsewhere —
;; leaves the reader's pile when the conversations are next read
(add-watch conv/lists ::held-decided
           (fn [_ _ _ ls]
             (let [gid (or @graph @store/current)
                   done (set (keep (fn [cv] (let [m (first (:messages cv))]
                                              (when (and (str/starts-with? (str (:key m)) "held:") (seq (:cards m)) (every? :status (:cards m)))
                                                (:key m))))
                                   (:conversations (get ls gid))))]
               (when (seq done)
                 (when-let [gone (seq (filter #(and (unsure-of (:data %)) (held-card %) (done (held-key %))) @cards))]
                   (run! drop-card! gone))))))

(defn pending-marks
  "concept-id → :edit | :remove | :other for the undecided change cards of
   the open graph's sitting — the map lights those topics."
  []
  (when (store/append-to? @graph)
    (into {} (for [c @cards :when (= :change (:card c))
                   :let [{:keys [concept kind]} (:data c)] :when concept]
               [concept kind]))))

;; --- the assistant in a conversation (wiki/Code.md § Conversations) ---------
;; Only when asked (conv/ask!): it reads the conversation, what it is on — the
;; node, a link's two ends, the graph — through the read tools, and answers as
;; a message; changes it proposes are cards stored with that message, accepted
;; or discarded by whoever reads them (`conv-apply!`, written as them).

(def ^:private conv-reads
  ;; the graph's reads, no map: an answer is a message, not a view — and never a
  ;; person's own sessions (search-sessions, load-session): a conversation is read by all
  #{"search-nodes" "open-node" "list-nodes" "list-edges" "find-cycles" "check-cqs" "describe-ontology" "check-model"
    "list-conversations" "open-conversation"})

(defn- server-read
  "Read tool `tname` run on graph `gid` by the server: a promise of its text,
   cut at 6 000 characters (\"\" when it does not answer)."
  [gid tname args]
  (-> (sync/graph-op "tools" {:graph gid :name tname :args args})
      (p/then #(let [s (str %)] (if (> (count s) 6000) (str (subs s 0 6000) "…") s)))
      (p/catch (fn [_] ""))))

(defn- conv-about
  "What conversation `c` is on, in words, and as the graph has it now — the
   node, a link's two ends, material's node, else the graph's vocabulary.
   Promise of [words text]."
  [gid {{:keys [kind id from type to node]} :target}]
  (let [kg (store/kg)
        title #(or (get-in kg [:concepts % :title]) %)]
    (p/let [parts (p/all (case kind
                           "node" [(server-read gid "open-node" {:id id})]
                           "edge" [(server-read gid "open-node" {:id from}) (server-read gid "open-node" {:id to})]
                           ("object" "item") [(server-read gid "open-node" {:id node})]
                           [(server-read gid "describe-ontology" {})]))]
      [(case kind
         ;; i18n-ignore
         "node" (str "узел «" (title id) "» (" id ")")
         ;; i18n-ignore
         "edge" (str "связь «" (title from) "» —" (rel-label (keyword type)) "→ «" (title to) "» (" from " " type " " to ")")
         ;; i18n-ignore
         ("object" "item") (str "материал узла «" (title node) "» (" node ")")
         ;; i18n-ignore
         (str "граф целиком (" (count (:concepts kg)) " узлов)"))
       (str/join "\n\n" (remove str/blank? parts))])))

(defn- conv-instruction [words]
  (let [p (fold/profile (store/kg))]
    (str
     ;; i18n-ignore
     "Ты — ассистент в обсуждении графа знаний «" (store/graph-title @store/current) "» (онтология: " (:title p) "). Люди обсуждают " words "."
     ;; i18n-ignore
     " Тебя позвали: ответь на последнее обращение к тебе, учитывая всё обсуждение, — по существу и коротко, как коллега в чате."
     ;; i18n-ignore
     " Нужные подробности смотри инструментами (open-node, list-edges, search-nodes, list-conversations) — не выдумывай."
     ;; i18n-ignore
     " Граф ты не меняешь и обсуждение не закрываешь. Если обсуждение просит ИЗМЕНИТЬ граф — связь не в ту сторону, добавить владельца или поле,"
     ;; i18n-ignore
     " переименовать, убрать узел или связь, добавить узел или связь, — предложи изменения: каждое примет или отклонит человек."
     ;; i18n-ignore
     "\nОтвечай ТОЛЬКО валидным JSON без markdown:\n{\"note\":\"твой ответ в обсуждение, обычным текстом\","
     ;; i18n-ignore
     " \"concepts\":[{\"id\":\"slug нового узла\",\"type\":\"тип\",\"title\":\"…\",\"definition\":\"…\",\"properties\":{\"поле\":\"значение\"},\"why\":\"почему\"}],"
     ;; i18n-ignore
     " \"edges\":[{\"from\":\"id\",\"to\":\"id\",\"type\":\"id связи\",\"why\":\"…\"}],"
     ;; i18n-ignore
     " \"changes\":[{\"id\":\"id существующего узла\",\"title\":\"новое название — только если меняется\",\"definition\":\"новое определение целиком — только если меняется\",\"properties\":{\"поле\":\"новое значение\"},\"why\":\"…\"}],"
     ;; i18n-ignore
     " \"removals\":[{\"id\":\"id узла, который больше не действует\",\"why\":\"…\"}], \"unlinks\":[{\"from\":\"id\",\"type\":\"id связи\",\"to\":\"id\",\"why\":\"…\"}]}"
     ;; i18n-ignore
     "\nСвязь не в ту сторону — это unlinks старой и edges новой. Всё, кроме note, — только когда об изменении просят."
     ;; i18n-ignore
     "\nТипы узлов:\n" (profile/node-type-lines p) "\nСвязи:\n" (profile/relation-lines p)
     (content-language) (answer-language))))

(defn- conv-transcript
  "Conversation `c`'s messages as the model reads them."
  [{:keys [messages]}]
  (str/join "\n" (for [{:keys [author name at text source cards]} messages]
                   (str "- " (if (= "assistant" author)
                               ;; i18n-ignore
                               "Ассистент (ты)"
                               name)
                        (when at (str ", " (.slice (.toISOString (js/Date. at)) 0 10))) ": " text
                        ;; i18n-ignore
                        (when (seq source) (str "\n  [из документа: «" source "»]"))
                        (when (seq cards)
                          ;; i18n-ignore
                          (str "\n  [предложено: " (str/join "; " (for [c cards] (str (conv/card-line c cards) (when (:status c) (str " — " (:status c)))))) "]"))))))

(defn- conv-cards
  "The changes an answer proposes → the cards stored with its message: a new
   node (its id not in the graph), a link (both ends in the graph or new
   here, not there yet), an edit of a node (only what differs), the removal
   of a node or of a link that is there. What points at nothing is dropped.
   ponytail: checked against the browser's rows — a big graph's window may
   not hold a far node; the guard still judges every accept."
  [kg {:keys [concepts edges changes removals unlinks]}]
  (let [n (atom 0) id! #(str "k" (swap! n inc))
        s #(some-> % str str/trim not-empty)
        node #(get-in kg [:concepts (str %)])
        made (set (keep #(s (:id %)) concepts))
        edge? (fn [{:keys [from type to]}] (some #(and (= (str from) (:from %)) (= (keyword type) (:type %)) (= (str to) (:to %))) (:edges kg)))
        why #(some-> (s (:why %)) (subs 0 (min 500 (count (s (:why %))))))]
    (vec (take 20 (concat
                   (for [c concepts :let [id (s (:id c))] :when (and id (s (:title c)) (not (node id)))]
                     (cond-> {:id (id!) :kind "node" :node id :title (s (:title c)) :definition (str (:definition c "")) :why (why c)}
                       (s (:type c)) (assoc :type (s (:type c)))
                       (map? (:properties c)) (assoc :properties (typing/json-props (:properties c)))))
                   (for [e edges :when (and (s (:type e)) (every? #(or (node %) (made (str %))) [(:from e) (:to e)]) (not (edge? e)))]
                     {:id (id!) :kind "link" :from (str (:from e)) :type (s (:type e)) :to (str (:to e)) :why (why e)})
                   (for [ch changes :let [c (node (:id ch)) payload (when c (edit-of c ch))] :when payload]
                     {:id (id!) :kind "edit" :node (str (:id ch)) :set payload :lines (edit-lines c payload) :why (why ch)})
                   (for [r removals :let [c (node (:id r))] :when (and c (not= :deprecated (:status c)))]
                     {:id (id!) :kind "remove" :node (str (:id r)) :why (why r)})
                   (for [e unlinks :when (and (s (:type e)) (edge? e))]
                     {:id (id!) :kind "unlink" :from (str (:from e)) :type (s (:type e)) :to (str (:to e)) :why (why e)}))))))

(defn- conv-answer!
  "The assistant's answer in conversation `c` of graph `gid` (the open
   graph): it reads the conversation and what it is on, may look further
   with the read tools, and answers. Every call through the budget
   (llm/admit). Promise of {:text :cards}."
  [gid c]
  (p/let [[words about] (conv-about gid c)
          reply (tools/converse!
                 {:system (conv-instruction words)
                  ;; i18n-ignore
                  :user (str "КАК ЭТО В ГРАФЕ СЕЙЧАС:\n" about "\n\nОБСУЖДЕНИЕ:\n" (conv-transcript c))
                  ;; a plain-text answer is an answer too
                  :parse text-or-json
                  :reparse? true
                  :task :conversation
                  :ctx {:kg (store/kg) :graph-id gid :allowed conv-reads}})]
    (let [;; each made on the graph as its rows stand now: its base (`conv-apply!`)
          cards (mapv #(assoc % :base (store/seed-head gid)) (conv-cards (store/kg) reply))
          note (some-> (:note reply) str str/trim)
          text (cond (seq note) note (seq cards) (t :ui/conv-ai-proposes))]
      (if (str/blank? text)
        (p/rejected (ex-info (t :ui/conv-ai-empty) {}))
        {:text (subs text 0 (min 4000 (count text))) :cards cards}))))

(defn- conv-payload "An edit card's new values, as an edit writes them." [card]
  (cond-> (select-keys (:set card) [:title :definition])
    (map? (get-in card [:set :properties])) (assoc :properties (typing/json-props (get-in card [:set :properties])))))

(defn- conv-apply!
  "A change card of a conversation accepted by the person (claimed on the
   server already, conv/claim!): its change written as theirs, through the
   guard, as event `id`, made against the card's base (`:base`, ops/based).
   Promise of {:change id}, or {:error words} when the guard refuses —
   {:stale true} too when what it changes changed since it was proposed."
  [{:keys [kind node from type to] :as card} id]
  (let [ev (case kind
             "node" (ops/accept-node (concept-payload {:id node :type (:type card) :title (:title card) :definition (:definition card)
                                                       :properties (:properties card)}))
             "link" (ops/accept-edge {:from from :to to :type (keyword type) :provenance :llm-drafted :justification (:why card)})
             "edit" (ops/edit node (conv-payload card) :material)
             "remove" (ops/deprecate-node node)
             "unlink" (ops/discard-edge {:from from :type (keyword type) :to to}))
        id (or id (str (random-uuid)))]
    (p/let [err (store/append! (ops/based (assoc ev :ev/id id) (:base card)) {:quiet #{:stale-base}})]
      (cond
        (= :stale-base (get-in err [:detail :error])) {:error (t :chat/stale-card) :stale true}
        err {:error (or (some-> @store/error-words (apply [err])) (t :chat/card-refused))}
        :else {:change id}))))

(defn- conv-now
  "An edit card of a conversation against its node as it stands now: lines
   [field now proposed] — what «Apply anyway» overwrites — or nil."
  [{:keys [kind node] :as card}]
  (when-let [c (and (= "edit" kind) (get-in (store/kg) [:concepts node]))]
    (let [p (conv-payload card)] (edit-lines c (or (edit-of c p) p)))))

(reset! conv/assistant {:answer! conv-answer! :apply! conv-apply! :now conv-now})

(declare say!)

(defn- shareable?
  "Has this sitting an exchange to share — a person's turn and an answer?"
  []
  (let [ws (set (keep #(when-not (str/blank? (str (:text %))) (:who %)) @msgs))]
    (and @store/current (ws :user) (ws :llm))))

(defn- pile-line
  "An undecided card of the pile, in a few words."
  [kg {:keys [card data]}]
  (let [title #(or (get-in kg [:concepts % :title]) %)]
    (case card
      (:concept :type :change) (str "«" (:title data) "»")
      :edge (str (title (:from data)) " —" (rel-label (keyword (or (:type data) (default-relation)))) "→ " (title (:to data)))
      :relation (str (:from-title data) " —" (:label data) "→ " (:to-title data))
      :question (:question data)
      nil)))

(defn share!
  "«Share with the team»: this sitting becomes a conversation colleagues
   see — on the node the person is on, else on the graph — its first
   messages the chat's last ~20 turns (the person's as theirs, the
   assistant's as «Assistant»), the undecided cards summed up as the last."
  []
  (let [gid @store/current kg (store/kg)
        nid (when (= :topic (:kind @focus)) (:id @focus))
        cut #(let [s (str/trim (str %))] (if (> (count s) 4000) (str (subs s 0 3999) "…") s))
        turns (->> @msgs (filter #(#{:user :llm} (:who %))) (remove #(str/blank? (str (:text %)))) (take-last 20)
                   (mapv (fn [m] {:text (cut (:text m)) :ai (= :llm (:who m))})))
        pending (keep #(pile-line kg %) (remove pinned? @cards))
        turns (cond-> turns
                (seq pending) (conj {:ai true :text (cut (t :chat/share-pending {"{n}" (count pending)
                                                                                  "{list}" (str/join "\n" (map #(str "• " %) (take 30 pending)))}))}))
        ;; shared twice as it stands: the same conversation (the server answers with the one under this key)
        sitting (do (flush-save!) (or (:at (:current (session/load!))) (:text (first @msgs))))
        k (str "share:" sitting ":" (count (filter #(#{:user :llm} (:who %)) @msgs)))]
    (-> (conv/start! gid (if (get-in kg [:concepts nid]) {:kind "node" :id nid} {:kind "graph"}) nil {:messages turns :key k})
        (p/then (fn [cv] (swap! msgs conj {:who :sys :conversation {:graph gid :id (:id cv)}
                                           :text (t :chat/shared {"{what}" (if (= "node" (get-in cv [:target :kind]))
                                                                             (str "«" (get-in kg [:concepts (get-in cv [:target :id]) :title]) "»")
                                                                             (t :chat/shared-graph))})})))
        (p/catch (fn [e] (say! (str (t :chat/error-prefix) (ex-message e))))))))

;; --- views ------------------------------------------------------------------

;; --- the ontology interview (wiki/Profiles.md §Competency questions) -------
;; Participatory prompting (OntoChat, arXiv 2408.15256): the assistant asks,
;; the author answers — who they are, what the graph is FOR, scenarios, data
;; examples. Out of it: a user story, COMPETENCY QUESTIONS as cards, and the
;; profile derived from the accepted ones — every relation born justified
;; by a question. Gaps are then the fold's to compute, never the model's.

(def ^:private max-asks 4)
(def ^:private min-asks 2)   ; one rich answer is not yet the whole picture

(defn- ontology-instruction [asks]
  (str
   ;; i18n-ignore
   "Ты помогаешь куратору спроектировать онтологию графа знаний (типы узлов и типы связей)." "\n"
   ;; i18n-ignore
   "Метод — вопросы компетенции: граф обязан отвечать на вопросы, которые куратору важны." "\n"
   ;; i18n-ignore
   "Сначала выясни: кто пользователь графа (агент-программист, новички, поддержка…), для чего граф," "\n"
   ;; i18n-ignore
   "2–3 сценария использования и примеры данных. Спрашивай по ОДНОМУ вопросу за раз." "\n"
   ;; business dogfood 2026-10-15: one rich first answer and the model proposed at
   ;; once — the ontology had no type for the systems and documents the author named
   ;; i18n-ignore
   "Прежде чем предлагать, проверь, что словарь покрывает то, чего касается работа: люди и команды," "\n"
   ;; i18n-ignore
   "системы и инструменты, документы и записи, правила и пороги, метрики — о том, чего не знаешь, спроси." "\n"
   ;; i18n-ignore
   "Отвечай ТОЛЬКО валидным JSON без markdown. Пока чего-то не хватает: {\"ask\":\"один вопрос\"}." "\n"
   ;; i18n-ignore
   "Когда достаточно (или тебя просят закончить) — предложи:" "\n"
   ;; i18n-ignore
   "{\"title\":\"название онтологии\",\"story\":\"история пользователя в 3–5 предложениях: кто, зачем, сценарии\"," "\n"
   ;; i18n-ignore
   " \"node_types\":[{\"id\":\"slug\",\"label\":\"как называется\",\"description\":\"одно предложение: что такое узел этого типа\"}]," "\n"
   ;; i18n-ignore
   " \"cqs\":[{\"question\":\"вопрос компетенции, например «Кто выполняет процесс X?»\"," "\n"
   ;; i18n-ignore
   "          \"relation\":{\"id\":\"slug\",\"label\":\"читается как\",\"inverse\":\"обратно читается как\",\"from\":\"id типа\",\"to\":\"id типа\",\"description\":\"одно предложение: что значит связь и в какую сторону читается\"}," "\n"
   ;; i18n-ignore
   "          \"asks_from\":\"id типа узла, О КОТОРОМ спрашивают (X в примере)\"}]," "\n"
   ;; i18n-ignore
   " \"ordering\":\"id связи, задающей порядок (что идёт за чем; from идёт ПОСЛЕ to) — ровно одна, между узлами одного типа\"," "\n"
   ;; i18n-ignore
   " \"note\":\"короткий комментарий\"}" "\n"
   ;; i18n-ignore
   "Каждая связь должна отвечать хотя бы на один вопрос; 5–12 вопросов, 3–8 типов. Не используй id implements, extends." "\n"
   ;; i18n-ignore
   "Принципы проектирования — держись их и, задавая вопросы, помогай куратору их соблюсти:" "\n"
   (design/lines design/ontology :ru)
   (cond
     (>= asks max-asks)
     ;; i18n-ignore
     "\nВопросов больше НЕ задавай — предложи онтологию по тому, что уже известно."
     (< asks min-asks)
     ;; i18n-ignore
     (str "\nЗадано вопросов: " asks ". Пока их меньше " min-asks ", не предлагай — спроси (если только тебя не просят закончить)."))))

(defn- included?
  "Is declaration `k` (a type or relation id) the included FIBO pack's (`fibo/…`)?"
  [k]
  (str/starts-with? (profile/qname k) "fibo/"))

(defn- fibo-block
  "The interview started from FIBO (issue #17): the pack's declarations as the
   new ontology will include them (`fibo/` names, read-only), and how to build
   on them. Empty while the pack's seed is on its way (asked at the choice)."
  []
  (when-let [kg (when (:start @onto) (store/kg-of sync/fibo-pack))]
    (let [q #(str "fibo/" %)
          kinds {:interface "интерфейс" :value-type "тип значения"}]   ; i18n-ignore
      (str
       ;; i18n-ignore
       "\nОнтология начинается с модуля FIBO «кредитный риск» (EDM Council): он ВКЛЮЧЁН в неё и только для чтения. Его объявления:" "\n"
       (str/join "\n" (for [[id n] (sort-by key (:concepts kg))]
                        (str "- " (q id) " (" (get kinds (:kind n) "тип") "): " (:title n) " — " (:definition n))))   ; i18n-ignore
       "\n"
       (str/join "\n" (for [e (:edges kg) :when (not (#{:implements :extends} (:type e)))]
                        (str "- связь " (q (name (:type e))) ": " (q (:from e)) " → " (q (:to e)) " («" (:label e) "»)")))   ; i18n-ignore
       (str/join "" (for [e (:edges kg) :when (#{:implements :extends} (:type e))]
                      (str "\n- " (q (:from e)) " " (name (:type e)) " " (q (:to e)))))
       ;; i18n-ignore
       "\nСпрашивай ТОЛЬКО о том, чего в модуле нет. Где тип или связь FIBO подходит по смыслу — бери её id как есть (fibo/Loan, fibo/hasBorrower) в from, to, asks_from и relation.id и не заводи своего с тем же смыслом." "\n"
       ;; i18n-ignore
       "У интерфейса FIBO (fibo/CreditAgreement, fibo/PartyRole …) не бывает узлов: свой тип, который им является, дай в node_types с полем \"implements\":\"fibo/…\" (только интерфейс). Объявления fibo/ не меняй и не повторяй в node_types." "\n"))))

(defn- origin
  "Where a type or relation on an interview card comes from, the interview
   started from FIBO: :from-fibo (included), :adapted (an own type
   implementing a FIBO interface) or :added."
  [k]
  (cond (included? k) :from-fibo
        (some #(when (= k (:id %)) (some-> (:implements %) included?)) (:node-types @onto)) :adapted
        :else :added))

(defn start-ontology-interview!
  "A fresh sitting in a graph with no ontology yet: the assistant opens.
   Where the FIBO pack is installed, the sitting first offers to start from
   it (`start-choice`)."
  [graph-id]
  (when (new-conversation!)
  (reset! graph graph-id)
  (reset! onto {:graph graph-id :asks 0 :accepted []})
  (swap! msgs conj {:who :llm :text (t :chat/onto-opening)})))

(defn- start-choice
  "«Start from FIBO (finance)» / «Start empty» — the interview's first step
   where the opt-in pack is installed, until one is picked (absent elsewhere)."
  []
  (when-let [urn (and @onto (not (contains? @onto :start)) (empty? (:accepted @onto)) (sync/pack-offer sync/fibo-pack))]
    [:div.msg.msg-llm.start-choices
     [:div.row
      [:button.primary.start-fibo {:on-click #(do (store/kg-of sync/fibo-pack)   ; its declarations, for the prompt
                                                  (swap! onto assoc :start urn)
                                                  (swap! msgs conj {:who :llm :text (t :chat/onto-fibo-start)}))}
       (t :ui/start-fibo)]
      [:button.start-empty {:on-click #(swap! onto assoc :start nil)} (t :ui/start-empty)]]
     [:p.muted.fibo-notice (t :ui/fibo-notice)]]))

(defn- cq-card [i {:keys [question relation asks_from]}]
  {:card :cq
   :data {:id (str "cq-" (random-uuid) "-" i) :question question
          :relation (cond-> {:id (keyword (:id relation)) :label (or (:label relation) (:id relation))}
                      (seq (:inverse relation)) (assoc :inverse (:inverse relation))
                      (seq (:description relation)) (assoc :description (:description relation))
                      (seq (:from relation)) (assoc :from #{(keyword (:from relation))})
                      (seq (:to relation)) (assoc :to #{(keyword (:to relation))}))
          :asks-from (some-> asks_from keyword)}})

(defn- ontology-turn!
  "A turn of the interview: the conversation so far (`history` — the summary
   and the recent turns, bounded) and this answer."
  [home text & [said]]
  (let [hist (history) before (set @cards)]
  (swap! msgs conj (cond-> {:who :user :text text} (and said (not= said text)) (assoc :said said)))
  (reset! busy true)
  (-> (p/let [{raw :text} (llm/ask! (with-memory-note (str (ontology-instruction (:asks @onto)) (fibo-block) (model-language true) (answer-language)) hist)
                                    (wire/joined (conj hist {:role :user :text (or said text)}))
                                    {:task :design})]
        (when (store/append-to? home)
          (let [ops (parse-reply raw)]
            (if (and (seq (:ask ops)) (< (:asks @onto) max-asks) (empty? (:cqs ops)))
              (do (swap! onto update :asks inc)
                  (swap! msgs conj {:who :llm :text (:ask ops)}))
              (let [cqs (filter #(and (seq (:question %)) (seq (get-in % [:relation :id]))) (:cqs ops))]
                (swap! onto assoc :story (:story ops) :title (:title ops)
                       :node-types (vec (for [t (:node_types ops) :when (seq (:id t))]
                                          (cond-> {:id (keyword (:id t)) :label (or (:label t) (:id t))}
                                            (seq (:description t)) (assoc :description (:description t))
                                            (seq (:implements t)) (assoc :implements (keyword (:implements t))))))
                       :ordering (some-> (:ordering ops) keyword))
                ;; the graph the interview made takes the name it arrived at — unless someone named it
                (when (and (seq (:title ops)) (= (:untitled @onto) (store/graph-title home)))
                  (store/rename-graph! home (:title ops))
                  (swap! onto dissoc :untitled))
                (when (empty? @cards) (reset! decided 0))
                (swap! cards (fn [cs] (-> (vec (remove #(= :profile-next (:card %)) cs))
                                          (into (map-indexed cq-card cqs))
                                          (conj {:card :profile-next :data {:id "profile-next"}}))))
                (swap! msgs conj (cond-> {:who :llm :text (str (:story ops) (when (seq (:note ops)) (str "\n\n" (:note ops))))}
                                   (turn-cards before) (assoc :cards (turn-cards before)))))))))
      (p/catch (fn [e] (swap! msgs conj {:who :sys :text (str (t :chat/error-prefix) (ex-message e))})))
      (p/finally #(reset! busy false)))))

(defn accept-cq! [c]
  (swap! onto update :accepted conj (:data c))
  (resolve-card! c))

(defn- derive-profile
  "The profile the accepted questions imply: their relations (deduped by
   id), the node types they name, one ordering relation. Labels come from
   the model's node_types list; a type only a relation names gets its id."
  [{:keys [graph title story accepted node-types ordering]}]
  (let [rels (vals (into {} (map (fn [{:keys [relation]}] [(:id relation) relation])) accepted))
        named (into {} (map (juxt :id identity)) node-types)
        type-ids (distinct (concat (map :id node-types) (mapcat #(concat (:from %) (:to %)) rels)))
        ;; the ordering relation is OPTIONAL (2026-11-19): the model's choice when
        ;; it was accepted, else one between nodes of one type, else none — «the
        ;; first relation» made «role performs process» the order, and the map
        ;; stacked every node in one column (real-model run 2026-11-20)
        ord (or (when (some #(= ordering (:id %)) rels) ordering)
                (:id (first (filter #(and (seq (:from %)) (= (:from %) (:to %))) rels))))]
    {:id (str "onto-" graph) :title (or title story "") :brief (or story "")
     :node-types (vec (for [id type-ids] (merge {:id id :label (name id)} (select-keys (named id) [:label :description]))))
     :relations (vec (for [r rels] (cond-> (select-keys r [:id :label :inverse :from :to :description])
                                     (= ord (:id r)) (assoc :ordering? true))))}))

(defn compose-profile!
  "The accepted competency questions become an ONTOLOGY GRAPH (the interview
   door, 2026-11-20): «Онтология: …» with the types and relations they imply
   and one `cq-raised` per question, so every relation is born justified;
   the graph the interview ran in is bound to it, and what the author told
   the interview is then read as that graph's content — node and link cards
   through the usual two-step intake. Refused (shown) when the vocabulary
   is unsound."
  []
  (let [o @onto
        home (:graph o)
        p (derive-profile o)]
    (cond
      (empty? (:accepted o)) (swap! msgs conj {:who :sys :text (t :chat/onto-accept-first)})
      (profile/problems p) (swap! msgs conj {:who :sys :text (str (t :chat/onto-problems) (pr-str (profile/problems p)))})
      ;; an interview with no graph of its own (its first answer makes one, `send-now!`): nothing to bind
      (nil? home) (swap! msgs conj {:who :sys :text (t :chat/onto-no-graph)})
      (not (store/append-to? home)) (refuse-foreign!)
      (store/read-only? home) (offer-copy! {:compose true})
      :else
      (when-let [oid (store/new-ontology-graph! (str (t :ui/ontology-of) " " (or (not-empty (:title o)) (store/graph-title home)))
                                                (when-not (:start o) p))]
        ;; started from FIBO: the pack included first, then only what is the ontology's own
        ;; (FIBO's types and relations come with the include; an own type implementing a
        ;; FIBO interface says so) — ponytail: a FIBO relation drawn between own types is
        ;; dropped, the include brings the relation, not that edge
        (store/after! (when-let [urn (:start o)]
                        (p/let [err (sync/start-from-pack! oid urn)
                                own (concat (store/vocabulary-ops {:node-types (remove (comp included? :id) (:node-types p))
                                                                   :relations (remove (comp included? :id) (:relations p))})
                                            (for [t (:node-types o) :when (and (:implements t) (included? (:implements t)) (not (included? (:id t))))]
                                              [:edge-set (profile/qname (:id t)) :implements (profile/qname (:implements t)) {}]))]
                          (or err (when (seq own) (store/append! {:ev/type :change :ops (vec own)})))))
          (fn [err]
        (if err
          (do (reset! store/last-error err) (reset! onto nil))
        ;; bound once the server has the ontology: before, bind! finds it empty
        (store/after-all!
         (vec (for [{:keys [question relation asks-from]} (:accepted o)]
                (let [inverse? (boolean (and asks-from (contains? (:to relation) asks-from)
                                             (not (contains? (:from relation) asks-from))))]
                  (store/append! (ops/raise-cq {:id (str "cq-" (random-uuid)) :question question
                                                :pattern (cond-> {:relation (:id relation)}
                                                           asks-from (assoc :from-type asks-from)
                                                           inverse? (assoc :inverse? true))})))))
         (fn [_]
        (swap! cards (fn [cs] (vec (remove #(#{:profile-next :cq} (:card %)) cs))))
        (store/switch-graph! home)
        (store/after! (store/bind! home oid) (fn [err]
        (if err
          (do (reset! store/last-error err) (reset! onto nil))
          (let [answers (str/join "\n\n" (for [m @msgs :when (= :user (:who m))] (:text m)))]
            (swap! msgs conj {:who :sys :text (t :chat/onto-done {"{title}" (store/graph-title oid)
                                                                   "{t}" (count (:node-types p)) "{r}" (count (:relations p))
                                                                   "{q}" (count (:accepted o))})})
            (reset! onto nil)
            ;; the answers named real things (people, systems, steps): read them as content
            (when (seq answers)
              (content-intake! home {:name (t :chat/interview-answers) :text answers} nil)))))))))))))))

(defn- rel-label
  "A relation named on a card, in the model's own words."
  [type]
  (profile/label (store/profile) type))

;; --- gaps the competency questions leave (wiki/Profiles.md §CQ, slice c) ---
;; The fold computes which nodes leave which questions unanswered; the
;; assistant's part is to LOOK for the answer — in the node's source when it
;; has one, else among the nodes that already exist — and propose it as
;; cards. The model never declares a gap closed; an accepted edge does.

(defn- node-source
  "The source id a node is grounded in, if any."
  [kg id]
  (some #(when (and (= id (:from %)) (= :grounded-in (:type %))) (:to %)) (:edges kg)))

(defn- gap-instruction [kg node {:keys [question pattern]} source-text]
  (let [p (fold/profile kg)
        r (profile/relation p (:relation pattern))
        inverse? (:inverse? pattern)
        ;; the type of the node that would answer: the relation's other end
        want (if inverse? (:from r) (:to r))
        cands (for [[id c] (:concepts kg) :when (and (not= id (:id node)) (or (empty? want) (want (:kind c))))]
                (str id " — " (:title c)))]
    (str
     ;; i18n-ignore
     "Ты помощник куратора базы знаний. Онтология: " (:title p) ". Узел «" (:title node) "» (" (name (or (:kind node) "node")) ")"
     ;; i18n-ignore
     " не отвечает на вопрос компетенции: «" question "».\n"
     ;; i18n-ignore
     "Ответ — связь " (name (:id r)) " («" (:label r) "»"
     ;; i18n-ignore
     (when (seq want) (str "; с узлом типа " (str/join "|" (map name want)))) "): "
     (if inverse?
       ;; i18n-ignore
       (str "{from: ОТВЕТ, to: \"" (:id node) "\"}")
       ;; i18n-ignore
       (str "{from: \"" (:id node) "\", to: ОТВЕТ}"))
     "\n"
     ;; i18n-ignore
     "Существующие узлы, которые могут быть ответом (используй их id): " (if (seq cands) (str/join "; " cands) "нет") "\n"
     (if source-text
       ;; i18n-ignore
       "Ниже источник, на котором основан узел. Ответ бери ТОЛЬКО из него: существующий узел — в edges; если ответа в базе нет, а в источнике есть — новый узел в concepts с цитатой-основанием и связь к нему."
       ;; i18n-ignore
       "Источника нет: предлагай ТОЛЬКО существующие узлы; ничего не выдумывай.")
     "\n"
     ;; i18n-ignore
     "Отвечай ТОЛЬКО валидным JSON без markdown:\n"
     "{\"edges\":[{\"from\":\"id\",\"to\":\"id\",\"why\":\"…\",\"stated\":true}],"
     ;; i18n-ignore
     " \"concepts\":[{\"id\":\"slug\",\"type\":\"" (name (or (first want) (:kind node) "node")) "\",\"title\":\"…\",\"definition\":\"…\",\"evidence\":\"цитата\",\"stated\":true}],"
     ;; business dogfood 2026-10-15: half the answers were the model's inference,
     ;; said only in the note — the card must carry it
     ;; i18n-ignore
     "\n stated: true — источник говорит это прямо; false — это твой вывод (тогда объясни в why)."
     ;; i18n-ignore
     " \"note\":\"одна строка: что нашёл или что в источнике ответа нет\"}"
     (when source-text
       ;; i18n-ignore
       (str "\n\nИсточник:\n" (fold/source-window source-text [(:evidence node) (:title node)] 15000))))))

(defn fill-gap!
  "Look for the answer to one unanswered question of one node: in its
   source when it has one, else among existing nodes → proposal cards."
  [node-id {:keys [id question pattern] :as cq}]
  ;; another graph's cards are never claimed for this one (review 2026-10-16 A9)
  (cond (foreign?) (refuse-claim!)
        (store/read-only? @store/current) (offer-copy! {:gap [node-id cq]})
        :else
  (when-not @busy
    (let [home @store/current
          kg (store/kg)
          node (get-in kg [:concepts node-id])
          src (node-source kg node-id)
          r (profile/relation (fold/profile kg) (:relation pattern))]
      (when (and node r)
        (reset! busy true)
        (reset! graph home)
        (swap! msgs conj {:who :user :text (t :chat/gap-ask {"{node}" (:title node) "{q}" question})})
        (-> (p/let [text (when src (-> (blobs/get-text (str src ".md")) (p/catch (fn [_] nil))))
                    raw (llm/chat! (str (gap-instruction kg node cq text) (content-language) (answer-language))
                                   ;; i18n-ignore
                                   "Найди ответ."
                                   {:task :design})]
              (when (store/append-to? home)
                (let [ops (parse-reply raw)
                      want-type (keyword (name (or (first (if (:inverse? pattern) (:from r) (:to r))) (:kind node) "node")))
                      ;; new nodes: the wanted type, grounded in the source the answer came from
                      ;; the CARD carries the typed, grounded node too: accept
                      ;; builds its payload from the card, and the raw model map
                      ;; was refused untyped or accepted ungrounded (review
                      ;; 2026-10-16 A21)
                      nodes (vec (for [c (:concepts ops) :when (seq (:id c))]
                                   (cond-> (assoc c :type (name want-type))
                                     (and src text) (assoc :source-id src))))
                      ;; the edge always has the node at the end the question fixes
                      edges (vec (for [e (:edges ops)
                                       :let [other (if (:inverse? pattern) (:from e) (:to e))]
                                       :when (and (seq other) (not= other node-id))]
                                   (cond-> (if (:inverse? pattern)
                                             {:from other :to node-id :type (name (:id r)) :why (:why e)}
                                             {:from node-id :to other :type (name (:id r)) :why (:why e)})
                                     (false? (:stated e)) (assoc :stated false))))]
                  ;; nodes first, then the edges — each through the guard (the
                  ;; server's, in backend mode); only what it let in becomes a card
                  (store/after-all!
                   (concat (map #(store/append! (ops/propose-node (concept-payload %) :llm-drafted)) nodes)
                           (map #(store/append! (ops/propose-edge (cond-> {:from (:from %) :to (:to %) :type (:id r)
                                                                           :provenance :llm-drafted :justification (:why %)}
                                                                    (false? (:stated %)) (assoc :inferred? true))))
                                edges))
                   (fn [rs]
                     (let [ok-c (vec (keep-indexed (fn [i c] (when (nil? (nth rs i)) c)) nodes))
                           ok-e (vec (keep-indexed (fn [i e] (when (nil? (nth rs (+ (count nodes) i))) e)) edges))]
                       (reset! store/last-error nil)
                       (swap! msgs conj {:who :llm :text (or (:note ops) (if (or (seq ok-c) (seq ok-e)) (t :chat/gap-found) (t :chat/gap-nothing)))})
                       (when (empty? @cards) (reset! decided 0))
                       (swap! cards into (concat (ops->cards {:concepts ok-c})
                                                 (for [e ok-e] {:card :edge :data e})))))))))
            (p/catch (fn [e] (swap! msgs conj {:who :sys :text (str (t :chat/error-prefix) (ex-message e))})))
            (p/finally #(reset! busy false))))))))

(def ^:private gap-rows 6)

(defn- gaps-card
  "Pinned above the pile while any node leaves a question
   unanswered — computed by the fold at render, never stored."
  []
  (let [kg (store/kg)
        gaps (fold/cq-gaps kg)
        ;; what the server's add-ons say of the graph (E13), with the gaps
        ext (sync/addon-problems @store/current)]
    (when (or (seq gaps) (seq ext))
      (let [rows (for [[nid qs] (sort-by (fn [[nid]] (get-in kg [:concepts nid :title])) gaps) q qs] [nid q])
            n-q (count (distinct (map (comp :id second) rows)))]
        [:div.card.card-build.card-gaps
         [:span.card-tag (t :chat/gaps-tag)]
         (when (seq gaps) [:p (t :chat/gaps-lead {"{n}" (count gaps) "{m}" n-q})])
         (for [[nid q] (take gap-rows rows)]
           ^{:key (str nid (:id q))}
           [:div.gap-row
            [:a {:href (str "#/c/" (js/encodeURIComponent nid))} (get-in kg [:concepts nid :title] nid)]
            [:span.muted " — " (:question q)]
            (when (llm/ready?)
              [:button.gap-find {:disabled (or @busy (foreign?)) :on-click #(fill-gap! nid q)} (t :chat/find-answer)])])
         (when (> (count rows) gap-rows) [:p.muted (t :chat/gaps-more {"{n}" (- (count rows) gap-rows)})])
         [fields/addon-gaps (take gap-rows ext) #(get-in kg [:concepts % :title])]
         (when (> (count ext) gap-rows) [:p.muted (t :chat/gaps-more {"{n}" (- (count ext) gap-rows)})])]))))

;; --- adversarial competency questions (wiki/Profiles.md §CQ, slice d) ---
;; VSPO-style: the model is shown the vocabulary, the questions already
;; asked, a sample of nodes and the fold's mechanical pitfalls, and asked
;; for the questions a USER of this graph would ask that it cannot answer
;; yet — each with the relation that would answer it (an existing one, or a
;; new one, which joins the ontology additively on accept). Pitfalls it
;; sees come back as prose for the author; nothing changes by itself.

(defn- probe-instruction [kg]
  (let [p (fold/profile kg)
        by-kind (group-by :kind (vals (:concepts kg)))
        sample (for [t (profile/node-types p) :let [cs (take 5 (get by-kind (:id t)))] :when (seq cs)]
                 (str (name (:id t)) ": " (str/join ", " (map :title cs))))
        asked (map :question (vals (:cqs kg)))
        pits (fold/ontology-pitfalls kg)]
    (str
     ;; i18n-ignore
     "Ты проверяешь онтологию графа знаний на полноту и ошибки моделирования. Онтология: " (:title p)
     (when (seq (:brief p)) (str ". " (:brief p))) "\n"
     ;; i18n-ignore
     "Типы узлов:\n" (profile/node-type-lines p) "\n"
     ;; i18n-ignore
     "Связи (id — как читается; типы от → к):\n" (profile/relation-lines p) "\n"
     ;; i18n-ignore
     "Вопросы компетенции, которые граф уже обязан отвечать: " (if (seq asked) (str/join " | " asked) "нет") "\n"
     ;; i18n-ignore
     "Примеры узлов: " (if (seq sample) (str/join "; " sample) "граф пока пуст") "\n"
     (when (seq pits)
       ;; i18n-ignore
       (str "Что движок уже заметил: " (str/join "; " (map #(str (name (:kind %)) " " (pr-str (:detail %))) pits)) "\n"))
     ;; i18n-ignore
     "Задача: 1) предложи 3–6 НОВЫХ вопросов компетенции, которые пользователь этого графа задал бы, а словарь пока не может ответить" "\n"
     ;; i18n-ignore
     "(или отвечает, но вопрос ещё не записан). Для каждого — связь, которая на него отвечает: существующая (её id) или новая (id, как читается," "\n"
     ;; i18n-ignore
     "обратно, от какого типа к какому; типы — только из списка). 2) назови ошибки моделирования, если видишь: тип, который на деле" "\n"
     ;; i18n-ignore
     "другой тип; связь, которую используют в обе стороны; то, что лучше выразить иначе. Не предлагай id implements, extends." "\n"
     ;; i18n-ignore
     "Отвечай ТОЛЬКО валидным JSON без markdown:" "\n"
     ;; i18n-ignore
     "{\"cqs\":[{\"question\":\"…\",\"relation\":{\"id\":\"slug\",\"label\":\"читается как\",\"inverse\":\"обратно\",\"from\":\"id типа\",\"to\":\"id типа\"},\"asks_from\":\"id типа узла, о котором спрашивают\",\"new\":true}]," "\n"
     ;; i18n-ignore
     " \"pitfalls\":[{\"what\":\"что не так\",\"fix\":\"что сделать\"}]," "\n"
     ;; i18n-ignore
     " \"note\":\"одна строка\"}")))

(defn probe-ontology!
  "Ask the model for the questions this ontology cannot answer yet and the
   pitfalls it sees → `:cq-draft` cards and a message. Author's tap only."
  []
  (if (foreign?) (refuse-claim!)
  (when-not @busy
    (let [home @store/current kg (store/kg)]
      (do
        (reset! busy true)
        (reset! graph home)
        (swap! msgs conj {:who :user :text (t :chat/probe-ask)})
        (-> (p/let [raw (llm/chat! (str (probe-instruction kg) (model-language) (answer-language))
                                   ;; i18n-ignore
                                   "Проверь онтологию."
                                   {:task :design})]
              (when (store/append-to? home)
                (let [ops (parse-reply raw)
                      cqs (filter #(and (seq (:question %)) (seq (get-in % [:relation :id]))) (:cqs ops))
                      pits (filter #(seq (:what %)) (:pitfalls ops))]
                  (swap! msgs conj {:who :llm :text (str (or (:note ops) "")
                                                         (when (seq pits)
                                                           (str "\n" (t :chat/probe-pitfalls) "\n"
                                                                (str/join "\n" (for [{:keys [what fix]} pits] (str "— " what (when (seq fix) (str " → " fix))))))))})
                  (when (empty? @cards) (reset! decided 0))
                  (swap! cards into (map-indexed (fn [i cq] (-> (cq-card i cq) (assoc :card :cq-draft) (assoc-in [:data :new?] (boolean (:new cq))))) cqs)))))
            (p/catch (fn [e] (swap! msgs conj {:who :sys :text (str (t :chat/error-prefix) (ex-message e))})))
            (p/finally #(reset! busy false))))))))

(defn accept-cq-draft!
  "A probed question joins the graph: its relation first when the ontology
   lacks it (and any node type it names), then the question — all through
   the guard, so a bad relation is refused where the author can see it."
  [{:keys [data] :as c}]
  (let [{:keys [question relation asks-from]} data
        kg (store/kg)
        p (store/profile)
        ;; a vocabulary lives in an ontology graph: the relation (and a type it
        ;; names, when it is not there) is written there — this graph, when it is
        ;; one; else the one this graph is bound to, when it is on this device
        lacking (concat (for [tid (distinct (concat (:from relation) (:to relation))) :let [id (profile/qname tid)]]
                          {:card :type :data {:id id :title id}})
                        (for [f (:from relation) to (:to relation)]
                          {:card :relation :data (assoc (select-keys relation relation-words)
                                                        :id (profile/qname (:id relation)) :from (profile/qname f) :to (profile/qname to))}))
        oid (get-in kg [:ontology :graph])
        ;; the relation's write answers once the server stored it: the
        ;; question goes only then, onto the vocabulary that now has it
        written (cond
                  (profile/relation p (:id relation)) nil
                  (:ontology-graph? kg) (add-lacking! @store/current lacking)
                  (and oid (store/graph-on-device? oid)) (add-lacking! oid lacking)
                  :else {:error :unknown-relation :detail (:id relation)})]
    (store/after!
     written
     (fn [err]
       (if (:error err)
         (reset! store/last-error err)
         (when-let [rel (profile/relation (store/profile) (:id relation))]
           ;; an interface is no type a question asks about: the guard would refuse it, the relation written
           (let [asks-from (when (profile/node-type-of (store/profile) asks-from) asks-from)
                 inverse? (boolean (and asks-from (contains? (:to rel) asks-from) (not (contains? (:from rel) asks-from))))]
             (store/after! (store/append! (ops/raise-cq {:id (str "cq-" (random-uuid)) :question question
                                                         :pattern (cond-> {:relation (:id rel)}
                                                                    asks-from (assoc :from-type asks-from)
                                                                    inverse? (assoc :inverse? true))}))
                           #(when (nil? %) (resolve-card! c))))))))))

(defmulti card-view :card)

(declare card-with-why)

(defmethod card-view :cq-draft [{:keys [data] :as c}]
  (let [{:keys [question relation asks-from new?]} data
        p (store/profile)
        tname (fn [k] (or (profile/kind-label p k) (some-> k name)))]
    [:div.card.card-cq.card-cq-draft
     [:span.card-tag (str (t :chat/cq-tag) (when new? (str " · " (t :chat/cq-new-relation))))]
     [:b question]
     [:p.muted (str (name (:id relation)) " — " (:label relation)
                    (when (:inverse relation) (str " / " (:inverse relation)))
                    (when (seq (:from relation)) (str " · " (tname (first (:from relation))) " → " (tname (first (:to relation)))))
                    (when asks-from (str " · " (t :chat/cq-asks-from) " " (tname asks-from))))]
     (when-let [q (fold/similar-question (store/kg) question)]
       [:p.card-dup (t :chat/cq-like {"{q}" (:question q)})])
     [:div.row
      [final/button :button.primary.cq-draft-accept {:disabled (foreign?) :on-click #(accept-cq-draft! c)} (t :chat/accept)]
      [final/button :button {:disabled (foreign?) :on-click #(resolve-card! c)} (t :chat/discard)]]]))

(defmethod card-view :cq [{:keys [data] :as c}]
  (let [{:keys [question relation asks-from]} data
        tname (fn [k] (or (some #(when (= k (:id %)) (:label %)) (:node-types @onto)) (some-> k name)))]
    [:div.card.card-cq
     [:span.card-tag (t :chat/cq-tag)]
     [:b question]
     [:p.muted (str (name (:id relation)) " — " (:label relation)
                    (when (:inverse relation) (str " / " (:inverse relation)))
                    (when (seq (:from relation)) (str " · " (tname (first (:from relation))) " → " (tname (first (:to relation)))))
                    (when asks-from (str " · " (t :chat/cq-asks-from) " " (tname asks-from))))]
     ;; started from FIBO: each name on the card says where it comes from
     (when (:start @onto)
       [:p.card-origin
        (for [k (distinct (remove nil? [(:id relation) (first (:from relation)) (first (:to relation))]))
              :let [o (origin k)]]
          ^{:key (str k)}
          [:span {:class (str "origin origin-" (name o))} (str (tname k) ": " (t (case o :from-fibo :chat/origin-from-fibo :adapted :chat/origin-adapted :chat/origin-added))) " "])])
     [:div.row
      [final/button :button.primary.cq-accept {:disabled (foreign?) :on-click #(accept-cq! c)} (t :chat/accept)]
      [final/button :button {:disabled (foreign?) :on-click #(resolve-card! c)} (t :chat/discard)]]]))

(defmethod card-view :profile-next [_]
  (let [n (count (:accepted @onto))
        ;; composing removes every question card: an undecided one was lost in
        ;; silence — with it the ordering relation (real-model run 2026-11-20)
        waiting (count (filter #(= :cq (:card %)) @cards))]
    [:div.card.card-build.card-profile-next
     [:span.card-tag (t :chat/profile-next-tag)]
     [:p (t :chat/profile-next-lead {"{n}" n})]
     (cond
       (pos? waiting) [:p.muted.cq-waiting (t :chat/onto-decide-rest {"{n}" waiting})]
       (pos? n) [final/button :button.primary.compose-profile {:disabled (or @busy (foreign?)) :on-click compose-profile!} (t :chat/compose-profile)]
       :else [:p.muted (t :chat/onto-accept-first)])]))

(defn derive-next!
  "The derived ontology's cards are decided: back to the graph the document
   was dropped in, bind it to the new ontology, read the document as content
   — or, with no such graph (a model extracted beside a data graph, or with
   none open), a new graph on the model named after the file."
  [{:keys [data] :as c}]
  (let [{:keys [graph ontology]} data]
    (resolve-card! c)
    (-> (with-text (:doc data))
        (p/catch (fn [_] (swap! msgs conj {:who :sys :text (t :chat/resume-no-text {"{name}" (get-in data [:doc :name])})}) nil))
        (p/then
         (fn [doc]
           (cond
             (nil? doc) nil
             graph
             (when (and (or (= graph @store/current) (store/switch-graph! graph)) (new-conversation!))
               (store/after! (store/bind! graph ontology)
                             #(if % (reset! store/last-error %) (content-intake! graph doc nil))))
             :else
             (when (new-conversation!)
               (store/after! (store/create-graph! (doc-stem doc) ontology)
                             #(when % (data-intake! % doc nil nil))))))))))

(defn- auto-box
  "«Accept everything it proposes» (Denis 2026-12-15), unticked by default:
   `on?` its state, `put!` takes the new one."
  [on? put!]
  [:label.auto-accept
   [:input.triage-auto {:type "checkbox" :checked (boolean on?) :on-change #(put! (.. % -target -checked))}]
   [:span (t :chat/auto-accept) [:span.muted (t :chat/auto-accept-hint)]]])

(defmethod card-view :derive-next [{:keys [data] :as c}]
  (let [open (count (filter #(#{:type :relation} (:card %)) @cards))
        whole? (store/whole-ontology? (:ontology data))
        title (if (:graph data) (store/graph-title (:graph data)) (doc-stem (:doc data)))
        words {"{doc}" (get-in data [:doc :name]) "{graph}" title}]
    [:div.card.card-build.card-derive-next
     [:span.card-tag (t :chat/derive-tag)]
     [:p (t (if (:graph data) :chat/derive-lead :chat/derive-new-lead) words)]
     ;; the file card's choice, carried on its document — changed here, it is this reading's
     [auto-box (get-in data [:doc :auto?])
      (fn [on?] (swap! cards (fn [cs] (mapv #(if (= (:id data) (get-in % [:data :id])) (assoc-in % [:data :doc :auto?] on?) %) cs))))]
     ;; the button only when it can go; until then why, where it will be
     (cond (pos? open) [:p.muted.derive-wait (t :chat/derive-wait {"{n}" open})]
           (not whole?) [:p.muted.derive-wait (t :ui/error-no-whole-ontology)]
           :else [final/button :button.primary.derive-go {:disabled (or @busy (foreign?)) :on-click #(derive-next! c)}
                  (t (if (:graph data) :chat/derive-go :chat/derive-new-go) words)])]))

(defmethod card-view :model-check [{:keys [data] :as c}]
  (let [open (count (filter #(#{:type :relation} (:card %)) @cards))
        oid (:ontology data)
        v (some-> (store/kg-of oid) fold/defined)
        ps (when v (typing/problems v))]
    [:div.card.card-build.card-model-check
     [:span.card-tag (t :ui/model-check)]
     (cond
       (or @busy (pos? open)) [:p.muted (t :chat/model-check-wait {"{n}" open})]
       (nil? v) nil
       (seq ps) [:<>
                 [:p (t :chat/model-check-problems {"{n}" (count ps)})]
                 [:ul.model-problems
                  (for [[i pr] (map-indexed vector (take 20 ps))
                        :let [{[h f] :at :keys [fix]} (fields/explained pr)]]
                    ^{:key i} [:li.model-problem [:b (str h (when f (str " · " f)))] " — " fix])]]
       (not (typing/typed? v)) [:p.model-check-ok (t :chat/model-check-untyped {"{n}" (count (:node-types v))})]
       :else [:p.model-check-ok (t :chat/model-check-ok {"{n}" (count (:node-types v)) "{i}" (count (:interfaces v)) "{v}" (count (:value-types v))})])
     [:div.row
      (when-let [g (:graph data)]
        [final/button :button.primary.model-check-data {:disabled (or @busy (pos? open))
                                           :on-click #(do (resolve-card! c) (when (store/switch-graph! g) (new-conversation!)))}
         (t :chat/model-check-open {"{graph}" (store/graph-title g)})])
      [final/button :button.model-check-done {:disabled (foreign?) :on-click #(resolve-card! c)} (t :chat/model-check-done)]]]))

(defmethod card-view :relation-draft [{:keys [data] :as c}]
  (let [waiting (count (filter #(= (:id data) (:waits-relation %)) @cards))]
    [:div.card.card-relation-draft
     [:span.card-tag (t :chat/relation-draft-tag)]
     [:b (t :chat/relation-draft-q {"{rel}" (:label data) "{onto}" (store/graph-title (:graph data))})]
     (when (seq (:examples data)) [:p.muted (t :chat/type-draft-examples {"{list}" (str/join "; " (:examples data))})])
     (when (pos? waiting) [:p.muted (t :chat/relation-draft-waiting {"{n}" waiting})])
     [:div.row
      [final/button :button.primary.relation-draft-accept {:disabled (foreign?) :on-click #(accept-relation-draft! c)} (t :chat/type-draft-add)]
      [final/button :button {:disabled (foreign?) :on-click #(resolve-card! c)} (t :chat/discard)]]]))

(defmethod card-view :type-draft [{:keys [data] :as c}]
  (let [waiting (count (filter #(= (:id data) (:waits-type %)) @cards))]
    [:div.card.card-type-draft
     [:span.card-tag (t :chat/type-draft-tag)]
     [:b (t :chat/type-draft-q {"{type}" (:title data) "{onto}" (store/graph-title (:graph data))})]
     (when (seq (:examples data)) [:p.muted (t :chat/type-draft-examples {"{list}" (str/join ", " (:examples data))})])
     (when (pos? waiting) [:p.muted (t :chat/type-draft-waiting {"{n}" waiting})])
     [:div.row
      [final/button :button.primary.type-draft-accept {:disabled (foreign?) :on-click #(accept-type-draft! c)} (t :chat/type-draft-add)]
      [final/button :button {:disabled (foreign?) :on-click #(resolve-card! c)} (t :chat/discard)]]]))

(defmethod card-view :triage [{:keys [data] :as c}]
  (let [{:keys [doc choice chars parts extent from to perspective own]} data
        home @store/current
        title (store/graph-title home)
        empty-open? (or (nil? home) (nothing-open?))
        onto? (:ontology-graph? (store/kg))
        model (own-model)
        ;; by id, not by value: two keystrokes before a re-render would miss the card
        set-in! (fn [k v] (swap! cards (fn [cs] (mapv #(if (= (:id data) (get-in % [:data :id])) (assoc-in % [:data k] v) %) cs))))
        choose! #(set-in! :choice %)
        option (fn [v label hint]
                 ^{:key v}
                 [:label.kind-choice {:class (when (= v choice) "on")}
                  [:input.triage-choice {:type "radio" :name (:id data) :value v :checked (= v choice) :on-change #(choose! v)}]
                  [:span [:b label] [:span.muted hint]]])
        ;; how much of it: asked when it is long or past today's budget
        long? (and chars (> chars first-chars))
        pages (:pages doc)
        how-much? (and chars (not (ontology-file? doc))
                       (or long? (> (doc-cost chars) (or (llm/left-today) js/Infinity)))
                       (or long? (and pages (> pages 1))))
        extent-opt (fn [v label & more]
                     ^{:key v}
                     [:label.kind-choice {:class (when (= v extent) "on")}
                      [:input.triage-extent {:type "radio" :name (str (:id data) "-extent") :value v :checked (= v extent)
                                             :on-change #(set-in! :extent v)}]
                      (into [:span [:b label]] more)])
        page-of (fn [e] (let [n (js/parseInt (.. e -target -value))] (when (pos-int? n) (min n pages))))
        page-input (fn [k cls v]
                     [:input {:class cls :type "number" :min 1 :max pages :default-value v :style {:width "5em"}
                              :aria-label (t (if (= k :from) :chat/extent-from :chat/extent-to))
                              :on-focus #(set-in! :extent "pages")
                              ;; past the last page: the last one, and shown so; emptied: none (`triage-go!`'s 1, or `from` alone)
                              :on-change #(set-in! k (page-of %))
                              ;; from the field itself: `v` is the last RENDER's, a keystroke behind when the machine is busy
                              :on-blur #(set! (.. % -target -value) (str (page-of %)))}])]
    ;; two questions, each under its own heading: what to do with it first, how
    ;; much of it to read second — only when that is a question (novice walk
    ;; 2026-12-11: one stack, the page range spread over three lines)
    [:div.card.card-triage
     [:span.card-tag (t :chat/triage-tag)]
     [:h4.triage-h (t :chat/triage-q {"{name}" (:name doc)})]
     (when (or onto? (not= "here" choice))
     [:div.kind-choices.triage-choices
      ;; a model graph: its types into this model, or a new model of its own
      (when onto?
        (option "here" (t :chat/triage-into-model) (t :chat/triage-into-model-hint {"{model}" title})))
      (if (and home empty-open?)
        (option "model" (t :chat/triage-model) (t :chat/triage-model-hint {"{model}" (t :ui/model-title {"{title}" title}) "{graph}" title}))
        (option "model" (t :chat/triage-extract) (t :chat/triage-extract-hint {"{model}" (t :ui/model-title {"{title}" (doc-stem doc)})})))
      (when-not (or empty-open? onto? (ontology-file? doc))
        (option "content" (t :chat/triage-content) (t :chat/triage-content-hint {"{graph}" title})))
      (when (and model (not empty-open?) (not onto?))
        (option "types" (t :chat/triage-types) (t :chat/triage-types-hint {"{model}" (store/graph-title model) "{graph}" title})))
      (when empty-open?
        (for [{:keys [id] :as o} (ready-models)]
          (option id (t :ui/new-graph-on-model {"{title}" (or (:title o) (store/graph-title id))}) (t :ui/new-graph-on-model-hint))))])
     ;; a reading INTO a model asks what the model is to describe (2026-12-11: a
     ;; business document gave its data entities as types, not how the work goes)
     (when (and (or (#{"model" "types"} choice) (and onto? (= "here" choice))) (not (ontology-file? doc)))
       (let [lens (fn [v label & more]
                    ^{:key v}
                    [:label.kind-choice {:class (when (= v perspective) "on")}
                     [:input.triage-perspective {:type "radio" :name (str (:id data) "-perspective") :value v
                                                 :checked (= v perspective) :on-change #(set-in! :perspective v)}]
                     (into [:span [:b label]] more)])]
         [:<>
          [:h4.triage-h.triage-what (t :chat/triage-perspective-q)]
          [:div.kind-choices.triage-perspectives
           (lens "data" (t :chat/perspective-data))
           (lens "business" (t :chat/perspective-business))
           (lens "own" (t :chat/perspective-own)
                 ;; semi-controlled: the card re-renders on every keystroke it keeps
                 [:input.triage-own {:type "text" :default-value own :placeholder (t :chat/perspective-own-ph)
                                     :aria-label (t :chat/perspective-own)
                                     :on-focus #(set-in! :perspective "own")
                                     :on-change #(set-in! :own (.. % -target -value))}])]]))
     (when how-much? [:h4.triage-h.triage-how-much (t :chat/triage-how-much)])
     (when (and chars (not (ontology-file? doc)))
       [:p.muted.triage-size (size-line chars parts)])
     (when how-much?
       [:div.kind-choices.triage-extents
        (extent-opt "all" (t :chat/extent-all))
        (when long? (extent-opt "first" (t :chat/extent-first {"{n}" (fmt-n first-chars)})))
        (when (and pages (> pages 1))
          (extent-opt "pages" (t :chat/extent-pages)
                      [:span.triage-range (page-input :from "triage-from" from) "–" (page-input :to "triage-to" to)]))])
     [auto-box (:auto data) #(set-in! :auto %)]
     [:div.row
      [final/button :button.primary.triage-go {:disabled (or @busy (foreign?)) :on-click #(triage-go! c)} (t :chat/triage-go)]
      [final/button :button {:disabled (foreign?) :on-click #(resolve-card! c)} (t :chat/discard)]]]))

(defn- unsure-line
  "«The AI is unsure: <reason>» — a muted warning on a card the model doubts."
  [data]
  (when-let [u (unsure-of data)] [:p.card-unsure (t :chat/unsure {"{why}" u})]))

(defn- chg-line [k old new]
  [:p.chg-line (when (seq k) [:span.muted (str k ": ")])
   (when (seq old) [:s old]) (when (seq old) " → ") [:ins new]])

(defn- held-line
  "What accepting card `c` does to a type or relation the ontology holds
   already: nothing, when it lacks nothing; the words a person asked to
   change, old → new; for a document's, that its own words stay and only what
   it lacks is added."
  [c kg deps]
  (let [{:keys [card data]} c
        have (if (= :type card) (get-in kg [:concepts (:id data)]) (relation-of kg (:id data)))]
    (cond
      (nil? have) nil
      (empty? (vocab-ops c kg (link-kinds (conj (vec deps) c)))) [:p.card-dup (t :chat/vocab-nothing-lacks)]
      (:asked data) [:<> (for [[k v] (asked-words c kg)] ^{:key k} [chg-line nil (clip (get have k)) (clip v)])]
      :else [:p.card-dup (t :chat/vocab-exists)])))

(defn- held-name
  "What a card calls type `id`: a document's by the ontology's own name when
   it holds it, for that is what stays; else as the card says (`title`)."
  [{:keys [data]} kg id title]
  (or (when-not (:asked data) (not-empty (get-in kg [:concepts id :title]))) title))

(defmethod card-view :type [{:keys [data] :as c}]
  (let [kg (store/kg) deps (seq (needed c @cards))
        ;; its links to what is no interface: not among those it will have, said below
        apart (set (left-out c kg (link-kinds (conj (vec deps) c))))
        links (keep (fn [[id title]] (when-not (apart id) title)) (map vector (:links data) (:link-titles data)))]
  [:div.card.card-type {:class (some->> (:kind data) name (str "card-"))}
   [:span.card-tag (t (case (:kind data) :interface :chat/interface-tag :value-type :chat/value-type-tag :chat/type-tag))]
   ;; a changed description is said once, old → new (`held-line`)
   [:b (held-name c kg (:id data) (:title data))] (when-not (:definition (asked-words c kg)) [:p (:definition data)])
   (when-let [fs (not-empty (get-in data [:properties "fields"]))]
     [:p.muted.card-fields (t :chat/vocab-fields {"{fields}" (str/join ", " (map key (sort-by key fs)))})])
   (when (seq links)
     [:p.muted.card-links (t (if (= :interface (:kind data)) :chat/vocab-extends :chat/vocab-implements)
                             {"{names}" (str/join ", " links)})])
   (for [text (when (seq apart) (not-linked [c] kg))] ^{:key text} [:p.muted.card-apart text])
   (when (seq (:evidence data)) [:p.muted "«" (:evidence data) "»"])
   [unsure-line data]
   [held-line c kg deps]
   (when (and (seq (get-in kg [:concepts (:id data) :properties "fields"])) (seq (get-in data [:properties "fields"])))
     [:p.muted.card-kept (t :chat/vocab-fields-kept)])
   (when deps
     [:p.muted.card-brings (t :chat/vocab-brings {"{names}" (str/join ", " (map #(get-in % [:data :title]) deps))})])
   [:div.row
    [accept-btn c {:class "type-accept"}]
    [final/button :button {:disabled (foreign?) :on-click #(discard! c)} (t :chat/discard)]]]))

(defmethod card-view :relation [{:keys [data] :as c}]
  [:div.card.card-relation
   [:span.card-tag (t :chat/relation-tag)]
   (let [kg (store/kg) from (held-name c kg (:from data) (:from-title data)) to (held-name c kg (:to data) (:to-title data))
         {:keys [label inverse]} (merge data (when-not (:asked data) (relation-of kg (:id data))))]
     [:<> [:b (str from " —" label "→ " to)]
      (when (seq inverse) [:p.muted (str to " —" inverse "→ " from)])])
   (when (:ordering? data) [:p.card-tag.relation-ordering (t :chat/relation-ordering)])
   (when (and (seq (:description data)) (not (:description (asked-words c (store/kg))))) [:p (:description data)])
   (when (seq (:evidence data)) [:p.muted "«" (:evidence data) "»"])
   [unsure-line data]
   [held-line c (store/kg) nil]
   (let [kg (store/kg) titles {(:from data) (:from-title data) (:to data) (:to-title data)}]
     [:<>
      (when-let [deps (seq (needed c @cards))]
        [:p.muted.card-brings (t :chat/vocab-brings {"{names}" (str/join ", " (map #(get-in % [:data :title]) deps))})
         (when (brings-unsure? kg c) [:<> " · " (t :chat/vocab-brings-unsure)])])
      (when-let [xs (bare-ends kg c)]
        [:p.muted.card-bare (t :chat/vocab-bare-ends {"{names}" (str/join ", " (map titles xs))})])])
   [:div.row
    ;; an undeclared end is never written as a bare type: no accept until its type is in
    (when-not (bare-ends (store/kg) c)
      [accept-btn c {:class "relation-accept"}])
    [final/button :button {:disabled (foreign?) :on-click #(discard! c)} (t :chat/discard)]]])

(defn- put-card-field!
  "Fill a field of a typed node card before it is accepted (nil removes it)."
  [c n v]
  (swap! cards (fn [cs] (mapv #(if (= % c)
                                 (update-in (dissoc % :refused) [:data :properties] (fn [ps] (let [ps (typing/json-props (or ps {}))]
                                                                             (if (nil? v) (dissoc ps n) (assoc ps n v)))))
                                 %) cs))))

(defn- card-form
  "The fields of node card `id` as a form; what was typed there and not taken
   kept in `typed-over` while it is shown."
  [id fs props put problems]
  (r/with-let [shown id]
    [fields/form fs props put problems
     {:scope [::card id] :on-why (fn [n w] (swap! typed-over assoc-in [id n] w) nil)}]
    (finally (swap! typed-over dissoc shown))))

(defmethod card-view :concept [{:keys [data] :as c}]
  ;; a typed graph's node card (typed ontologies): its fields as a form, the
  ;; required ones still missing named — accept appears once the node fits
  (let [p (fold/defined (store/kg)) kind (some-> (:type data) keyword)
        typed (and kind (typing/checked? p kind))
        props (typing/json-props (or (:properties data) {}))
        problems (when typed (typing/node-problems p {:kind kind :properties props} false))
        missing (sort (for [f (:fields (when typed (typing/describe p kind)))
                            :when (and (:required f) (nil? (get props (:name f))))] (:name f)))
        put-field! #(do (put-card-field! c %1 %2) nil)]  ; no write answer: nothing to take back
  [:div.card
   [:span.card-tag (let [p (store/profile)]
                     (if (nil? (:type data))
                       (t :chat/concept-tag)
                       (profile/kind-label p (keyword (:type data)))))]
   (when (false? (:stated data)) [:span.card-tag.tag-inferred (t :chat/inferred)])
   [:b (:title data)] [:p (:definition data)]
   (if-let [ps (seq (:passages c))]
     ;; a server session's candidate: the passages it rests on, with their documents
     [:ul.card-passages
      (for [[i {:keys [quote doc personal-quote]}] (map-indexed vector ps)]
        ;; a quote of personal data: whole for its owner here, redacted in what is written
        ^{:key i} [:li.muted "«" (or personal-quote quote) "»" (when doc [:span.card-passage-doc (str " — " doc)])])]
     (when-let [q (not-empty (or (:evidence data) (:said data)))] [:p.muted "«" q "»"]))
   [unsure-line data]
   (when-let [d (fold/near-duplicate (store/kg) data)]
     [:p.card-dup (t :chat/looks-like {"{title}" (:title d)})])
   (when typed [:div.card-fields
                [card-form (:id data) (:fields (typing/describe p kind)) props put-field! problems]
                [fields/stray (:fields (typing/describe p kind)) props put-field!]
                (when (seq missing)
                  ;; the fields by their labels, as the form above shows them (not raw ids)
                  (let [by-name (into {} (map (juxt (comp str :name) identity)) (:fields (typing/describe p kind)))]
                    [:p.card-missing (t :chat/card-missing {"{fields}" (str/join ", " (map #(if-let [f (by-name (str %))] (fields/field-label f) (str %)) missing))})]))])
   (when (or (seq (:objects c)) (seq (:questions c)))
     [:div.card-drafts
      (for [[k tag text] [[:objects #(str (t :chat/object-tag) " · " (i18n/enum-label "okind" (keyword (or (:kind %) "explanation")))) :text]
                          [:questions (constantly (t :chat/question-short)) :question]]
            [j x] (map-indexed vector (get c k))]
        ^{:key (str (name k) j)}
        [:label.draft {:class (when-not (:on? x) "off")}
         [:input {:type "checkbox" :checked (boolean (:on? x))
                  :on-change #(toggle-draft! c k j)}]
         [:span [:span.card-tag (tag x)] (if (= k :objects) (fold/marks->hiccup (text x) true) (text x))]])])
   [:div.row
    (when-not (or problems (unread? c)) [accept-btn c])
    [final/button :button {:disabled (foreign?) :on-click #(discard! c)} (t :chat/discard)]]]))

(defmethod card-view :edge [{:keys [data] :as c}]
  [:div.card
   [:span.card-tag (t :chat/edge-tag)]
   (when (false? (:stated data)) [:span.card-tag.tag-inferred (t :chat/inferred)])
   (let [title #(or (get-in (store/kg) [:concepts % :title]) %)]
     [:b (str (title (:from data)) " —" (rel-label (keyword (or (:type data) (default-relation)))) "→ " (title (:to data)))])
   (when (:why data) [:p (:why data)])
   (when (seq (:signals data)) [:p.muted (str (t :chat/engine-prefix) (str/join "; " (:signals data)))])
   [unsure-line data]
   [:div.row
    [accept-btn c]
    [final/button :button {:disabled (foreign?) :on-click #(discard! c)} (t :chat/discard)]]])

(defn- topic-name
  "A card names its topic by title, never by id («→ cte»): the graph's, else
   a topic proposed in this sitting, else the id."
  [id]
  (or (get-in (store/kg) [:concepts id :title])
      (some #(when (= id (get-in % [:data :id])) (get-in % [:data :title])) @cards)
      id))

(defmethod card-view :object [{:keys [data] :as c}]
  [:div.card
   [:span.card-tag (str (t :chat/object-tag) " → " (topic-name (:concept data)) " · "
                        (i18n/enum-label "okind" (keyword (or (:kind data) "explanation"))))]
   [:p (fold/marks->hiccup (:text data) true)]
   [:div.row
    [accept-btn c {:words :chat/accept-draft}]
    [final/button :button {:disabled (foreign?) :on-click #(discard! c)} (t :chat/discard)]]])

(defmethod card-view :exercise [{:keys [data] :as c}]
  (let [{:keys [spec rejected concept]} data]
    [:div.card.card-ex
     [:span.card-tag (str (t :chat/exercise-tag) " → " (or (get-in (store/kg) [:concepts concept :title]) concept)
                          " · " (if (= :python (ex/runtime spec)) "Python" "SQL")
                          " · " (case (ex/check-kind spec)
                                  :assert (t :ui/exercise-check-assert)
                                  :output (t :ui/exercise-check-output)
                                  (t :chat/check-rows)))]
     [:p (:stem spec)]
     [:pre.ex-code (:solution spec)]
     (when (= :assert (ex/check-kind spec)) [:pre.ex-code.ex-test (:test spec)])
     [:p.muted.verified (t :chat/exercise-verified {"{n}" rejected})]
     [:div.row
      [accept-btn c]
      [final/button :button {:disabled (foreign?) :on-click #(discard! c)} (t :chat/discard)]]]))

(defmethod card-view :version-of [{:keys [data] :as c}]
  (let [{:keys [new-title candidates pick]} data
        old (or pick (ffirst candidates))
        old-title (some (fn [[id title]] (when (= id old) title)) candidates)]
    [:div.card.card-version
     [:span.card-tag (t :chat/version-tag)]
     [:p (t :chat/version-q {"{new}" new-title "{old}" old-title})]
     (when (> (count candidates) 1)
       [:select.version-pick {:value old :on-change #(pick-version! c (.. % -target -value))}
        (for [[id title] candidates] ^{:key id} [:option {:value id} title])])
     [:div.row
      [final/button :button.primary.version-yes {:disabled (foreign?) :on-click #(version-answer! c true)} (t :chat/version-yes)]
      [final/button :button.version-no {:disabled (foreign?) :on-click #(version-answer! c false)} (t :chat/version-no)]]]))

(defmethod card-view :reversion-kept [{:keys [data] :as c}]
  (let [kg (store/kg) {:keys [concepts]} data]
    [:div.card.card-reversion-kept
     [:span.card-tag (t :chat/reversion-tag)]
     [:p (i18n/tk (fold/graph-kind (store/kg)) :chat/reversion-kept {"{n}" (count concepts)})]
     [:p.muted (str/join " · " (map #(get-in kg [:concepts % :title] %) (take 8 concepts)))
      (when (> (count concepts) 8) " …")]
     [:div.row
      [final/button :button.primary.reversion-kept-patch {:disabled (foreign?) :on-click #(kept-answer! c false)} (t :chat/reversion-kept-patch)]
      [final/button :button.reversion-kept-split {:disabled (foreign?) :on-click #(kept-answer! c true)} (t :chat/reversion-kept-split)]]]))

(defmethod card-view :reversion [{:keys [data] :as c}]
  (let [{:keys [source concept changed? quote]} data
        kg (store/kg)
        objs (filter #(and (= source (:grounded-in %)) (= :active (:status %)) (= concept (:concept-id %))) (vals (:objects kg)))]
    [:div.card.card-reversion {:data-concept concept :class (when changed? "quote-changed")}
     [:span.card-tag (t :chat/reversion-tag)]
     [:b (get-in kg [:concepts concept :title] concept)]
     (when changed?
       [:p.reversion-changed (t :chat/reversion-changed-quote {"{q}" (let [x (str quote)] (if (> (count x) 200) (str (subs x 0 200) "…") x))})])
     (for [o objs] ^{:key (:id o)} [:p.muted (let [x (fold/plain-text (:text o))] (if (> (count x) 160) (str (subs x 0 160) "…") x))])
     [:p (t :chat/reversion-q)]
     [:div.row
      [final/button :button.reversion-patch {:disabled (foreign?) :on-click #(reversion-answer! c :patch)} (t :chat/reversion-patch)]
      [final/button :button.primary.reversion-material {:disabled (foreign?) :on-click #(reversion-answer! c :material)} (t :chat/reversion-material)]]]))

(defn- when-open!
  "`f` once the open graph's rows are here (a copy just made) — at most 15 s."
  [f]
  (let [t0 (js/Date.now)]
    ((fn wait [] (if (or (not (store/loading?)) (> (- (js/Date.now) t0) 15000)) (f) (js/setTimeout wait 150))))))

(defn copy-and-continue!
  "«Duplicate and continue» on the read-only card: the example duplicated as
   the person's own graph (sync/duplicate!, ids kept — the pile's cards name
   the same nodes there) and what waited run in it: the card accepted, the
   file read, the ontology written, the question looked into, or the typed
   words read again. A failed copy keeps the card (the banner says why)."
  [{:keys [data] :as c}]
  (let [gid @store/current {:keys [accept triage compose gap intake]} (:then data)]
    (when-not (or @busy @store/opening)
      (drop-card! c)
      (p/let [to (sync/duplicate! gid (store/new-graph-id) (str (store/graph-title gid) " (2)"))]
        (if-not to
          (swap! cards conj c)
          (do (reset! graph to)
              (when (:graph @onto) (swap! onto assoc :graph to))
              ;; the address named the example: it names nothing now, the copy stays open
              (when (str/starts-with? (str js/location.hash) "#/g/") (set! js/location.hash "#/"))
              (swap! msgs conj {:who :sys :text (t :chat/read-only-copied {"{title}" (store/graph-title to)})})
              (when-open! #(when (= to @store/current)
                             (cond accept (accept! accept)
                                   triage (triage-go! triage)
                                   compose (compose-profile!)
                                   gap (apply fill-gap! gap)
                                   intake (data-intake! to nil nil intake))))))))))

(defn start-own!
  "«Start a new graph» on the read-only card: this sitting shelved (nothing
   deleted), the Graphs view's «new graph» form, the typed words back in the
   composer to send there."
  [{:keys [data] :as c}]
  (drop-card! c)
  (when (new-conversation!)
    (when-let [s (not-empty (get-in data [:then :typed]))] (reset! refill s))
    (set! js/location.hash "#/graphs")))

(defmethod card-view :read-only [{:keys [data] :as c}]
  (let [demo? (store/demo-original? @store/current)]
    [:div.card.card-build.card-read-only
     [:span.card-tag (t :chat/read-only-tag)]
     [:p (t (if demo? :chat/read-only-lead :chat/read-only-viewer))]
     (when demo?
       [:div.row
        [final/button :button.primary.read-only-copy {:disabled (or @busy (some? @store/opening)) :on-click #(copy-and-continue! c)}
         (t :chat/read-only-duplicate)]
        (when (seq (get-in data [:then :typed]))
          [final/button :button.read-only-new {:on-click #(start-own! c)} (t :chat/read-only-new)])])]))

(defmethod card-view :action [{:keys [data] :as c}]
  (let [run! (fn [_] (resolve-card! c) (tools/run-action! {:kg (store/kg) :graph-id @store/current} data))]
    [:div.card.card-action
     [:span.card-tag (t :chat/action-tag)]
     (if (:asks data)
       ;; questions asked in the same answer: clarify more, or build now (issue #6)
       [:<>
        [:p [:b (:label data)]]
        [:p.muted (t :chat/action-asks)]
        [:div.row
         [:button.action-clarify {:on-click #(some-> (js/document.querySelector ".composer textarea") .focus)} (t :chat/action-clarify)]
         [final/button :button.primary.action-do {:disabled (foreign?) :on-click run!} (t :chat/action-build-now)]]]
       [:div.row
        [final/button :button.primary.action-do {:disabled (foreign?) :on-click run!} (:label data)]
        [final/button :button.action-hide {:on-click #(resolve-card! c)} (t :chat/action-hide)]])]))

(defmethod card-view :item-draft [{:keys [data] :as c}]
  (let [{:keys [concept stem options key]} data]
    [:div.card.card-item-draft
     [:span.card-tag (str (t :chat/question-draft-tag) " → " (or (get-in (store/kg) [:concepts concept :title]) concept))]
     [:p [:b stem]]
     [:ol.q-options (for [[i o] (map-indexed vector options)]
                      ^{:key i} [:li {:class (when (= i key) "right")} o (when (= i key) " ✓")])]
     [:div.row
      [final/button :button.primary {:disabled (foreign?) :on-click #(accept-question! c)} (t :chat/accept)]
      [final/button :button {:disabled (foreign?) :on-click #(discard! c)} (t :chat/discard)]]]))

(defmethod card-view :build-next [{:keys [data] :as c}]
  (let [kg (store/kg) locale (store/locale-for-new)
        needed (questions-needed kg locale)
        ready (ready-topics kg locale)]
    [:div.card.card-build
     [:span.card-tag (t :chat/build-tag)]
     [:p (t :chat/build-lead {"{goal}" (:goal data)})]
     ;; a course from the topics that are ready, while the rest get questions
     (if (or (seq needed) (seq ready))
       [:div.row
        (when (seq ready)
          [final/button :button.primary.build-course {:disabled (or @busy (foreign?)) :on-click #(compose-course! c)}
           (t :chat/build-course {"{n}" (count ready)})])
        (when (seq needed)
          [final/button :button.build-questions {:class (when (empty? ready) "primary") :disabled (or @busy (foreign?)) :on-click #(draft-questions! needed)}
           (t :chat/build-questions {"{n}" (count needed)})])]
       [:p.muted (t :chat/build-accept-first)])]))

(defn- reread-steps!
  "Read just the missing steps' sections again, with their list as the
   step context; earlier proposals are named so they are not repeated. The
   document comes from the blob store and the missing steps are recounted
   — another re-read may have filled some."
  [{:keys [data] :as c}]
  (when-not (or @busy (foreign?))
    (let [{:keys [name source-id parent parent-at]} data
          home @store/current
          kg (store/kg)
          prior (filter #(= :concept (:of %)) (vals (:proposals kg)))
          p (store/profile)
          ord (profile/relation p (profile/ordering-relation p))
          kinds (seq (filter (set (:to ord)) (:from ord)))
          ;; the intake's «не повторяй» won over a plain «дай узел» (A9: the
          ;; model filed 2.B, 4.B and 5 as material on nodes of ANOTHER list,
          ;; and «Final buyer review» on the first buyer review) — a step of
          ;; this list is its own node
          framing (fn [steps]
                    ;; i18n-ignore — the material's framing for the model, not shown
                    (str "Это шаги нумерованного списка «" parent "», у которых в базе нет своего узла-шага: "
                         ;; i18n-ignore
                         (str/join ", " (map step-label steps)) ". Дай КАЖДОМУ шагу отдельный узел"
                         ;; i18n-ignore
                         (when kinds (str " типа " (str/join " или " (map clojure.core/name kinds))))
                         ;; i18n-ignore
                         ", названный по шагу, даже если похожий узел уже есть: тот описывает другое место"
                         ;; i18n-ignore
                         " материала, а шаг этого списка — отдельный узел."
                         (when (material?)
                           ;; i18n-ignore
                           " Подробности о существующих узлах — в objects.")
                         ;; i18n-ignore
                         "\n\nМатериал из файла «" name "», раздел «" parent "»:\n"
                         (str/join "\n" (map :text steps))))
          give-back! (fn [] (swap! cards #(into [c] %)) (swap! decided dec))]
      (resolve-card! c)
      (reset! graph home)
      (reset! busy true)
      (reset! progress {:i 0 :n 1 :step :concepts})
      (-> (p/let [text (blobs/get-text (str source-id ".md"))
                  l (first (filter #(= parent-at (:parent-at %)) (missing-in text prior)))]
            (if-not l
              (swap! msgs conj {:who :sys :text (t (if text :chat/missing-steps-none :chat/resume-no-text) {"{name}" name})})
              (do (swap! msgs conj {:who :sys :text (t :chat/missing-steps-reading {"{steps}" (str/join ", " (map step-label (:steps l)))})})
                  (p/let [r (intake-part! home {:name name :source-id source-id :steps-text (:list-text l)} (framing (:steps l)) prior
                                          #(swap! progress assoc :step %))]
                    (swap! msgs conj {:who :llm :text (t :chat/missing-steps-done {"{c}" (count (:concepts r))})})))))
          (p/catch (fn [e]
                     ;; a failed re-read gives the card back: it was the only
                     ;; way to ask again (review 2026-10-16)
                     (when-not (:wrong-graph (ex-data e)) (give-back!))
                     (swap! msgs conj {:who :sys :text (if (:wrong-graph (ex-data e))
                                                         (t :chat/wrong-graph)
                                                         (str (t :chat/error-prefix) (ex-message e)))})))
          (p/finally #(do (reset! busy false) (reset! progress nil)))))))

(defmethod card-view :missing-steps [{:keys [data] :as c}]
  [:div.card.card-missing-steps
   [:span.card-tag (t :chat/missing-steps-tag)]
   [:p (t :chat/missing-steps-lead {"{list}" (:parent data)})]
   [:ul.missing-steps (for [st (:steps data)] ^{:key (step-label st)} [:li (:title st)])]
   [:div.row
    [final/button :button.primary.missing-steps-read {:disabled (or @busy (foreign?)) :on-click #(reread-steps! c)} (t :chat/missing-steps-read)]
    [final/button :button.missing-steps-skip {:on-click #(resolve-card! c)} (t :chat/missing-steps-skip)]]])
;; --- cards that carry their event: an item of any kind, and a change to
;; something already in the graph — an edit (version), a removal, or any
;; other event, applied verbatim on accept

(defmethod card-view :item [{:keys [data] :as c}]
  (let [{:keys [primary-concept-id kind spec]} data]
    [:div.card.card-item
     [:span.card-tag (str (t :chat/item-tag) " → " (topic-name primary-concept-id)
                          " · " (i18n/enum-label "ikind" kind))]
     [:p [:b (or (:stem spec) (:text spec) (pr-str spec))]]
     (when-let [os (seq (:options spec))]
       [:ol.q-options (for [[i o] (map-indexed vector os)]
                        ^{:key i} [:li {:class (when (= i (:key spec)) "right")} o (when (= i (:key spec)) " ✓")])])
     [:div.row
      [accept-btn c]
      [final/button :button {:disabled (foreign?) :on-click #(discard! c)} (t :chat/discard)]]]))

(defn- apply-anyway!
  "A stale card (`stale?`) applied to the node as it stands now: made again
   on the current base (`based`), an edit's lines against the current values
   — what the person saw beside the proposal — then accepted. An edit the
   node now says whole leaves nothing to change: the card goes, the chat says so."
  [{:keys [data] :as c}]
  (let [edit? (= :edit (:kind data))
        [_ id payload] (first (:ops (:ev c)))
        n (get-in (store/kg) [:concepts id])
        p (if edit? (when n (edit-of n payload)) payload)]
    (if (and edit? (nil? p))
      (do (drop-card! c) (swap! msgs conj {:who :sys :text (t :chat/edit-nothing-left {"{title}" (:title data)})}))
      (let [again (cond-> (-> c (dissoc :refused) (assoc :ev (based (if edit? (ops/edit id p (:edit (:ev c))) (:ev c)))))
                    edit? (assoc-in [:data :lines] (edit-lines n p)))]
        (swap! cards (fn [cs] (mapv #(if (= % c) again %) cs)))
        (accept! again)))))

(defmethod card-view :change [{:keys [data] :as c}]
  (let [{:keys [kind title change lines concept]} data
        stale (stale? c)
        ;; changed since it was proposed: the node's values NOW beside the proposal
        now (when (and stale (= :edit kind)) (get-in (store/kg) [:concepts concept]))
        lines (if now (let [p (get-in c [:ev :ops 0 2])] (edit-lines now (or (edit-of now p) p))) lines)]
    [:div.card.card-change {:class (str "chg-" (name kind) (when stale " stale")) :data-concept concept}
     [:span.card-tag (str (t (case kind :edit :chat/change-tag :remove :chat/remove-tag :chat/other-tag))
                          (when change (t (if (= :material change) :chat/change-material :chat/change-patch))))]
     [:b title]
     (when stale [:p.card-stale {:role "alert"} (t :chat/stale-card)])
     ;; a changeset says why (the sentence of the text that asks for it)
     (when-let [w (not-empty (str (:why data)))] [:p.muted.chg-why "«" w "»"])
     (for [[i [k old new]] (map-indexed vector lines)]
       ^{:key i} [chg-line k old new])
     (if stale
       [:div.row
        [final/button :button.primary.stale-apply {:disabled (foreign?) :on-click #(apply-anyway! c)} (t :chat/stale-apply)]
        [final/button :button.stale-discard {:disabled (foreign?) :on-click #(discard! c)} (t :chat/discard)]]
       [:div.row
        [accept-btn c {:words :chat/apply}]
        [final/button :button {:disabled (foreign?) :on-click #(discard! c)} (t :chat/discard)]])]))

(defn- json-shown
  "A value the session keeps as JSON, as a person reads it: a text bare."
  [v]
  (let [x (try (js/JSON.parse (str v)) (catch :default _ v))]
    (if (string? x) x (js/JSON.stringify x))))

(defmethod card-view :contradiction [{:keys [data] :as c}]
  ;; a server reading's contradiction: the sides side by side — two documents,
  ;; or a document against what the graph holds (the graph's value stands
  ;; until the person decides); the answer is a Decision in the session and
  ;; only the winner is proposed (`contradiction-decide!`)
  (let [{:keys [about sides graph-value graph-by]} data]
    [:div.card.card-contra
     [:span.card-tag (t :chat/contra-tag)]
     [:b about]
     (when graph-value
       [:div.contra-side.contra-graph
        [:p (t :chat/contra-graph {"{value}" (json-shown graph-value)
                                   "{by}" (if (seq graph-by) (t :chat/contra-graph-by {"{name}" (fold/author-name (store/kg) graph-by)}) "")})]
        [:p.muted (t :chat/contra-graph-stands)]])
     (for [{:keys [passage quote doc value personal-quote]} sides]
       ^{:key passage}
       [:div.contra-side
        [:p.muted "«" (or personal-quote quote) "»" (when doc [:span.card-passage-doc (str " — " doc)])]
        (when (seq value) [:p [:b (json-shown value)]])
        [final/button :button {:disabled (foreign?) :on-click #(contradiction-decide! c passage)} (t :chat/contra-pick)]])
     (when graph-value
       [:div.row [final/button :button {:disabled (foreign?) :on-click #(contradiction-decide! c nil)} (t :chat/contra-keep)]])]))

(defmethod card-view :question [{:keys [data] :as c}]
  [:div.card.card-q
   [:span.card-tag (str (t :chat/question-tag) (topic-name (:concept data)))]
   [:p (:question data)]
   [:div.row
    [final/button :button.primary {:disabled (foreign?) :on-click #(accept! c)} (t :chat/enqueue)]
    [final/button :button {:disabled (foreign?) :on-click #(do (resolve-card! c) (decided-back! c "rejected"))} (t :chat/hide)]]])

(defn grow-textarea
  "One line tall, grows with its content (never scrolls inside), shrinks back on send;
   Enter sends, Shift+Enter for a newline (the kintale composer verbatim).
   Optional: `:!el` an atom that gets the element, `:on-key` sees a key
   first (true = it handled it), `:attrs` more attributes (the chat's
   completion list: role, aria-*)."
  [{:keys [!el]}]
  (let [!el (or !el (atom nil))
        fit! (fn []
               (when-let [^js el @!el]
                 (set! (.. el -style -height) "auto")
                 (set! (.. el -style -height)
                       (str (.-scrollHeight el) "px"))))]
    (fn [{:keys [value placeholder on-change on-submit on-key attrs]}]
      ;; semi-controlled: the DOM owns the text while typing (a value fed
      ;; through parent props dropped fast keystrokes — reagent's known
      ;; controlled-input race); the parent only ever *clears* it on send
      (r/after-render (fn []
                        (when-let [^js el @!el]
                          (when (and (= "" value) (not= "" (.-value el)))
                            (set! (.-value el) "")))
                        (fit!)))
      [:textarea (merge attrs
                        {:default-value (or value "") :placeholder placeholder :rows 1
                         :ref #(when % (reset! !el %))
                         :on-change #(on-change (.. % -target -value))
                         :on-key-down (fn [^js e]
                                        (when-not (and on-key (on-key e))
                                          (when (and (= "Enter" (.-key e)) (not (.-shiftKey e)))
                                            (.preventDefault e)
                                            (on-submit))))})])))

;; --- slash commands and «@» mentions ----------------------------------------
;; A message that starts with «/» is a COMMAND: run here, no model call, no
;; tokens. The composer completes the commands that apply now, their
;; arguments (a graph, a saved view, a past conversation) and, after «@»,
;; the graph's topics from the server's search. A mention reaches the model
;; as its exact id (said-with); the chat shows the text as typed.

(defonce ^:private confirm-new (r/atom false))   ; «new conversation» asked over undecided cards
(defonce ^:private file-input (atom nil))        ; the attach button's hidden input

(defn- say! [text] (swap! msgs conj {:who :sys :text text}) nil)

(defn said-with
  "What the model reads of `text`: the text, then the id of every topic
   mentioned in it — a mention whose «@Title» was deleted is not."
  [text mentions]
  (let [ms (distinct (filter #(str/includes? text (str "@" (:title %))) mentions))]
    (cond-> text
      (seq ms) (str "\n\n"
                    ;; i18n-ignore
                    "Упомянутые узлы (id — название):\n"
                    (str/join "\n" (for [{:keys [id title]} ms] (str id " — " title)))))))

(defn command? [text] (str/starts-with? (str text) "/"))

(defn- named
  "The one of `xs` called `q`: an exact title (any case), else the only one
   whose title holds it."
  [xs q]
  (let [l (str/lower-case (str/trim q)) low #(str/lower-case (str (:title %)))]
    (or (first (filter #(= l (low %)) xs))
        (let [hs (filter #(str/includes? (low %) l) xs)] (when (= 1 (count hs)) (first hs))))))

(defn graph-choices
  "The graphs a title opens: this device's, then the server's not here yet
   (the server's title wins); archived ones left out."
  []
  (let [srv (when (sequential? @sync/listed) @sync/listed)
        by-id (into {} (map (juxt :id identity)) srv)
        here (for [g @store/graphs :let [s (by-id (:id g))]]
               (cond-> g (:title s) (assoc :title (:title s)) s (assoc :archived (:archived s))))
        mine (set (map :id here))]
    (->> (concat here (remove (comp mine :id) srv))
         (remove :archived)
         (map #(update % :title (fn [tt] (or (not-empty tt) (:id %))))))))

(defn go-graph!
  "Graph `g` (one of `graph-choices`) open: this device's, else brought from
   the server; `then` once it is the open one."
  [{:keys [id] :as g} & [then]]
  (store/after! (cond (= id @store/current) nil
                      (store/graph-on-device? id) (store/switch-graph! id)
                      :else (sync/open-server-graph! g))
                (fn [_] (when (and then (= id @store/current)) (then)))))

(defn- open-graph! [q]
  (if-let [{:keys [title] :as g} (named (graph-choices) q)]
    (go-graph! g #(say! (t :chat/cmd-graph-opened {"{title}" title})))
    (say! (t :chat/cmd-no-graph {"{name}" q}))))

(defn- past-choices []
  (for [s (reverse (past-sessions)) :when (not (:current? s))]
    {:title (:title s) :at (:at s) :last (:last s)
     :when (.toLocaleString (js/Date. (:at s)) @i18n/locale #js {:day "numeric" :month "short" :hour "2-digit" :minute "2-digit"})}))

(defn- sessions! [q]
  (let [ps (past-choices)]
    (if (str/blank? q)
      ;; the palette's sessions view: the person's sessions on the server, then this device's sittings
      (palette/open-at! :sessions)
      (p/let [ss (refresh-sessions! q)]
        (cond
          (= 1 (count ss)) (load-session! (first ss))
          (seq ss) (say! (str (t :chat/cmd-sessions-head) "\n" (str/join "\n" (for [s ss] (str "· " (:title s) " — " (session-when (:at s)))))))
          :else (if-let [s (named ps q)] (open-past! s) (say! (t :chat/cmd-no-session {"{name}" q}))))))))

(defn- views! [] (p/catch (scene/views!) (fn [e] (say! (str (t :chat/error-prefix) (ex-message e))) nil)))

(defn- list-views! []
  (p/then (views!) (fn [vs] (when vs (say! (if (seq vs)
                                              (str (t :chat/cmd-views-head) "\n" (str/join "\n" (map #(str "· " (:title %)) vs)))
                                              (t :ui/views-none)))))))

(defn- open-view! [q]
  (p/then (views!) (fn [vs] (when vs (if-let [v (named vs q)] (scene/open! v) (say! (t :chat/cmd-no-view {"{name}" q})))))))

(defn- find! [q]
  (p/then (scene/find! q)
          (fn [a] (say! (if (:error a)
                          (str (t :chat/error-prefix) (:error a))
                          (t :chat/cmd-found {"{q}" q "{n}" (count (get (:scene a) "ids"))}))))))

(defn- budget! []
  (let [{:keys [tokens corrupt]} (llm/usage) b (llm/daily-budget)]
    (say! (if (or corrupt (nil? b))
            (t :ui/budget-corrupt)
            (t :chat/cmd-budget-line {"{used}" (fmt-n tokens) "{budget}" (fmt-n b) "{left}" (fmt-n (max 0 (- b tokens)))})))))

(defn- same-model? [a b] (= (select-keys a [:provider :model]) (select-keys b [:provider :model])))

(defn refresh-models!
  "Promise of the catalogue, read again — and when the sitting's model is no
   longer in it, the sitting goes back on automatic and says so (never
   another model than the one shown)."
  []
  (p/then (llm/models!)
          (fn [ms]
            (when-let [c @llm/choice]
              (when (and ms (not-any? #(same-model? c %) ms))
                (reset! llm/choice nil)
                (say! (t :chat/model-gone {"{model}" (llm/choice-label c)}))))
            ms)))

(defn choose-model!
  "The open sitting on model `c` ({:provider :model :name?} from the
   catalogue), nil: automatic, per task — said in a quiet line."
  [c]
  (reset! llm/choice (some-> c (select-keys [:provider :model :name])))
  (say! (if c (t :chat/model-set {"{model}" (llm/choice-label c)}) (t :chat/model-auto-set))))

(defn- model!
  "/model: the palette at its model view; /model default (auto) — back on
   automatic; /model <id or «provider · model»> — that one, when it is the
   only one the words name."
  [q]
  (let [l (str/lower-case (str/trim q))]
    (cond
      (str/blank? l) (palette/open-at! :model)
      ;; i18n-ignore
      (#{"default" "auto" "авто" "automatisch"} l) (choose-model! nil)
      :else (p/then (if (seq @llm/catalogue) (p/resolved @llm/catalogue) (refresh-models!))
                    (fn [ms]
                      (let [named-as (fn [f] (filter #(f (str/lower-case (:model %)) (str/lower-case (llm/choice-label %))) ms))
                            hits (named-as (fn [m lbl] (or (= l m) (= l lbl))))
                            hits (if (seq hits) hits (named-as (fn [_ lbl] (str/includes? lbl l))))]
                        (if (= 1 (count hits))
                          (choose-model! (first hits))
                          (say! (t :chat/model-none {"{q}" q})))))))))

(declare help!)

(defn new-model!
  "/ontology <title>: a model graph `title`, made and opened — the person's
   own act, as the «new graph» form's «Model only» — then its design proposed
   as cards (`design-model!`). Lines after the first are the person's words
   about it (a pasted description): the design reads them."
  [arg]
  (let [[title about] (map str/trim (str/split arg #"\n" 2))]
    (when-let [oid (store/new-ontology-graph! title)]
      (when (seq @cards) (new-conversation!))
      (say! (t :chat/graph-opened {"{title}" title}))
      (design-model! oid title about))))

(defn- commands
  "Every command: `:arg` its argument's hint (`:need` it is required: what
   to say when it is missing — how, with an example),
   `:choices` what the argument completes to, `:when` whether it applies
   now (absent = always), `:run` given the argument."
  []
  [{:cmd "new" :desc (t :chat/cmd-new)
    ;; = the ✎ control: undecided cards are asked about first
    :run #(if (seq @cards) (reset! confirm-new true) (new-conversation!))}
   {:cmd "sessions" :desc (t :chat/cmd-sessions) :arg (t :chat/arg-words) :run sessions!
    ;; this device's sittings complete it; bare, it opens the palette's sessions view (the server's too)
    :choices #(for [s (past-choices)] {:label (:title s) :hint (:when s) :desc (:last s)})}
   {:cmd "stop" :desc (t :chat/cmd-stop) :run stop!
    :when #(and @busy (> (:n @progress 0) 1))}
   {:cmd "attach" :desc (t :chat/cmd-attach) :run #(some-> ^js @file-input .click)}
   {:cmd "find" :desc (t :chat/cmd-find) :arg (t :chat/arg-words) :need :chat/cmd-find-need :run find!}
   {:cmd "views" :desc (t :chat/cmd-views) :run list-views!}
   {:cmd "view" :desc (t :chat/cmd-view) :arg (t :chat/arg-name) :need :chat/cmd-view-need :run open-view!
    :choices #(for [v (get @scene/listed @store/current)] {:label (:title v)})
    :on-open #(views!)}
   {:cmd "save" :desc (t :chat/cmd-save) :arg (t :chat/arg-name) :need :chat/cmd-save-need :when scene/on?
    :run #(p/then (scene/save! %) (fn [v] (say! (t :ui/view-saved {"{title}" (:title v)}))))}
   {:cmd "home" :desc (t :chat/cmd-home) :when scene/on? :run scene/home!}
   {:cmd "back" :desc (t :chat/cmd-back) :when scene/can-back? :run scene/back!}
   {:cmd "graph" :desc (t :chat/cmd-graph) :arg (t :chat/arg-name) :need :chat/cmd-graph-need :run open-graph!
    :choices #(for [g (graph-choices)] {:label (:title g) :hint (when (= (:id g) @store/current) (t :chat/cmd-graph-open))})
    :on-open sync/refresh-list!}
   {:cmd "graphs" :desc (t :chat/cmd-graphs) :run #(set! js/location.hash "#/graphs")}
   ;; «ontology», never «model» — that reads as the AI (Denis 2026-12-07); its ru/de names too
   ;; i18n-ignore
   {:cmd "ontology" :aliases #{"онтология" "ontologie"} :desc (t :chat/cmd-ontology) :arg (t :chat/arg-name) :need :chat/cmd-ontology-need
    :run new-model!}
   {:cmd "interview" :desc (t :chat/cmd-interview) :run #(start-ontology-interview! @store/current)
    :when #(and (nothing-open?) (llm/ready?) (not @onto))}
   ;; the AI model — the word «model» never names an ontology (see «ontology» above)
   ;; i18n-ignore
   {:cmd "model" :aliases #{"модель" "modell"} :desc (t :chat/cmd-model) :arg (t :chat/arg-model) :run model!
    ;; no :choices: the palette's model view IS its completion (kintale's model-picker)
    :when llm/choosable?}
   {:cmd "budget" :desc (t :chat/cmd-budget) :run budget!}
   {:cmd "compact" :desc (t :chat/cmd-compact) :when #(seq @msgs)
    ;; one already running (the meter's «…») is that compaction
    :run #(when-not @compacting (p/then (compact!) (fn [done?] (when-not done? (say! (t :chat/cmd-compact-nothing))))))}
   {:cmd "help" :desc (t :chat/cmd-help) :run help!}])

(defn- applies? [c] ((or (:when c) (constantly true))))
(defn- usage [{:keys [cmd arg]}] (str "/" cmd (when arg (str " <" arg ">"))))

(defn- help! []
  (say! (str (t :chat/cmd-help-head) "\n"
             (str/join "\n" (for [c (commands) :when (applies? c)] (str (usage c) " — " (:desc c)))))))

(defn- parse "«/graph  Park» → [\"graph\" \"Park\"]" [text]
  (let [[_ c arg] (re-find #"^/(\S*)\s*([\s\S]*)$" (str/trim text))]
    [(str/lower-case (str c)) (str/trim (str arg))]))

(defn- command-named
  "The command `c` names: its name or one of its aliases, else the only one
   whose name starts with it («/onto» → «/ontology»)."
  [c]
  (let [cs (commands) named? #(or (= c (:cmd %)) (contains? (:aliases %) c))]
    (or (some #(when (named? %) %) cs)
        (let [hs (filter #(some (fn [n] (str/starts-with? n c)) (cons (:cmd %) (:aliases %))) cs)]
          (when (and (seq c) (= 1 (count hs))) (first hs))))))

(defn run-command! [text]
  (let [[c arg] (parse text)
        cmd (command-named c)]
    (cond
      (nil? cmd) (say! (t :chat/cmd-unknown {"{cmd}" (str "/" c)}))
      (not (applies? cmd)) (say! (t :chat/cmd-not-now {"{cmd}" (str "/" c)}))
      ;; never «an argument is missing»: how, with an example (novice walk 2026-12-11)
      (and (:need cmd) (str/blank? arg)) (say! (t (:need cmd) {"{cmd}" (str "/" (:cmd cmd))}))
      (:arg cmd) ((:run cmd) arg)
      :else ((:run cmd)))
    true))

(defn- mention-query
  "After «@» (at the start or after a space), up to the caret on one line:
   [where the @ is, the words typed] — nil when there is none, or the words
   begin with a topic already picked."
  [text caret picked]
  (let [before (subs text 0 caret) i (.lastIndexOf before "@") q (subs before (inc i))]
    (when (and (>= i 0) (or (zero? i) (re-find #"\s" (subs before (dec i) i)))
               (not (str/blank? q)) (not (str/includes? q "\n")) (<= (count q) 60)
               (not-any? #(str/starts-with? q (:title %)) picked))
      [i q])))

(defn- named-by?
  "Does `lc` begin a completion row's command name or one of its aliases (a ru or de name too)?"
  [{:keys [label cmd]} lc]
  (or (str/starts-with? label (str "/" lc)) (some #(str/starts-with? % lc) (:aliases cmd))))

(defn- completion
  "What the composer offers for `text` with the caret at `caret`:
   {:kind :cmd|:arg|:mention :rows [{:label :hint :desc :text}] …} or nil.
   A row's :text is the composer's whole text once it is picked (a mention's
   is put in at the caret when picked)."
  [text caret picked found]
  (let [eol (let [i (.indexOf text "\n")] (if (neg? i) (count text) i))]
    (if (and (command? text) (<= caret eol))
      (let [[_ c sp arg] (re-find #"^/(\S*)(\s*)(.*)" text)
            lc (str/lower-case c)
            avail (filter applies? (commands))]
        (if (empty? sp)
          (let [rows (for [{:keys [cmd arg choices desc] :as x} avail]
                       {:label (str "/" cmd) :hint (when arg (str "<" arg ">")) :desc desc :cmd x
                        :text (str "/" cmd (when (or arg choices) " "))})]
            {:kind :cmd
             :rows (vec (concat (filter #(named-by? % lc) rows)
                                ;; «/нов» finds «new» by its description
                                (when (seq lc) (filter #(and (not (named-by? % lc))
                                                             (str/includes? (str/lower-case (:desc %)) lc)) rows))))})
          (when-let [{:keys [choices] :as x} (some #(when (or (= lc (:cmd %)) (contains? (:aliases %) lc)) %) avail)]
            (when choices
              (let [la (str/lower-case (str/trim arg))]
                {:kind :arg :cmd x
                 :rows (vec (take 8 (for [r (choices) :when (str/includes? (str/lower-case (str (:label r))) la)]
                                      (assoc r :text (str "/" lc " " (:label r))))))})))))
      (when-let [[i q] (mention-query text caret picked)]
        (when (= q (:q found))
          {:kind :mention :from i :rows (:rows found)})))))

(defn- topic-rows
  "The server's search hits as mention rows: topics only, title and type."
  [hits]
  (let [kg (store/kg) p (store/profile-of kg)]
    (vec (for [{:keys [id class title]} hits :when (and (= "concepts" class) (seq title))]
           {:id id :label title
            :hint (let [k (get-in kg [:concepts id :kind])]
                    (if (nil? k) (t :ui/topic-lower) (profile/kind-label p k)))}))))

(defn- composer
  "The chat's field — semi-controlled (grow-textarea) — with its completion
   list above it: an ARIA combobox whose options are commands, arguments
   or topics. `on-send` gets the text and the topics mentioned in it."
  [_]
  (let [;; the words a read-only example could not take, back to send elsewhere (`start-own!`)
        draft (r/atom (let [s @refill] (reset! refill nil) (or s ""))) !el (atom nil)
        at (r/atom {:text @draft :caret (count @draft)})   ; what the list is computed from
        dismissed (r/atom nil)            ; the text Esc closed the list on
        sel (r/atom 0)
        picked (r/atom [])                ; topics put in after «@»
        found (r/atom nil)                ; {:q :rows} — the search's answer for q
        timer (atom nil)
        asked (atom nil)                  ; the command whose choices were last asked for
        changed! (fn [v caret]
                   (reset! draft v) (reset! at {:text v :caret caret}) (reset! sel 0)
                   ;; an argument that lists what is on the server (views, graphs): asked
                   ;; for once as its command is typed out
                   (let [c (second (re-find #"^/(\S+)\s" v))]
                     (when (not= c @asked)
                       (reset! asked c)
                       (some-> (some #(when (= c (:cmd %)) (:on-open %)) (commands)) (apply []))))
                   (js/clearTimeout @timer)
                   (when-let [[_ q] (mention-query v caret @picked)]
                     (when (not= q (:q @found))
                       (let [gid @store/current]
                         (reset! timer (js/setTimeout #(-> (sync/search gid q 8)
                                                           (p/then (fn [hits] (reset! found {:q q :rows (topic-rows hits)})))
                                                           (p/catch (fn [_] nil)))
                                                      150))))))
        submit! (fn []
                (let [txt @draft]
                  (cond
                    (command? (str/trim txt)) (do (send! txt) (reset! draft ""))
                    ;; says what runs; the words stay in the field
                    @busy (send! txt)
                    :else (do (send! txt @picked)
                              (when-not (foreign?) (reset! draft "") (reset! picked []))))))
        ;; what is offered NOW — read from the atoms, never from a render's
        ;; closure: keys pressed faster than a render saw a stale list
        offer (fn []
                (let [{:keys [text caret]} @at
                      cm (when (and (= text @draft) (not= text @dismissed)) (completion text caret @picked @found))
                      rows (:rows cm)]
                  (assoc cm :text text :caret caret :rows rows :i (min @sel (max 0 (dec (count rows)))))))
        pick! (fn [{:keys [kind text caret from]} row]
                (let [^js el @!el
                      [v c] (if (= :mention kind)
                              (let [ins (str "@" (:label row) " ")]
                                (swap! picked conj {:id (:id row) :title (:label row)})
                                [(str (subs text 0 from) ins (subs text caret)) (+ from (count ins))])
                              [(:text row) (count (:text row))])]
                  (set! (.-value el) v) (.focus el) (.setSelectionRange el c c)
                  (changed! v c)))
        on-key (fn [^js e]
                 (let [{:keys [kind text rows i] :as o} (offer)]
                   (complete/on-key e rows i {:sel sel :pick! #(pick! o %) :close! #(reset! dismissed text)
                                              ;; Enter completes; on a command already complete it runs (sends) — typed
                                              ;; out without the space before an argument it may go without, too (/model)
                                              :enter? #(and (or (= :mention kind) (not= text (:text %)))
                                                            (not (and (= :cmd kind) (= (str/trim text) (str/trim (:text %)))
                                                                      (not (:need (:cmd %))) (not (:choices (:cmd %))))))})))]
    (fn [{:keys [ready?]}]
      (let [{:keys [rows i] :as o} (offer)
            open? (boolean (seq rows))
            ;; a file goes on at once, with the words typed before it
            attach! (fn [f] (attach-file! f {:text @draft :mentions @picked
                                             :sent! #(do (reset! draft "") (reset! picked []))}))]
        [:div.composer
         ;; a file dropped on the composer = the 📎 button
         {:on-drag-over (fn [^js e] (.preventDefault e))
          :on-drop (fn [^js e]
                     (let [fs (some-> e .-dataTransfer .-files array-seq vec)]
                       (when (seq fs)
                         (.preventDefault e)
                         (if (> (count fs) 1) (attach-files! fs) (attach! (first fs))))))}
         [:div.chat-field
          [grow-textarea
           {:value @draft :!el !el
            :placeholder (i18n/tk (fold/graph-kind (store/kg)) :chat/composer-placeholder)
            :attrs {:role "combobox" :aria-autocomplete "list" :aria-expanded open?
                    :aria-controls "chat-complete" :aria-activedescendant (when open? (str "chat-complete-" i))}
            :on-change #(changed! % (or (some-> ^js @!el .-selectionStart) (count %)))
            :on-key on-key
            ;; what was typed survives Enter while a call runs (the send
            ;; button is disabled then; Enter was not) — a command runs anyway
            :on-submit submit!}]
          [:label.chat-attach {:title (t :chat/attach-title)}
           [icons/icon :clip]
           [:input {:type "file" :accept accept-types :style {:display "none"} :multiple true
                    :ref #(reset! file-input %)
                    :on-change (fn [ev]
                                 (let [fs (vec (array-seq (.. ev -target -files)))]
                                   (cond (> (count fs) 1) (attach-files! fs)
                                         (seq fs) (attach! (first fs)))
                                   (set! (.. ev -target -value) "")))}]]
          ;; enabled while a call runs: Send then says what runs (`say-busy!`)
          [:button.primary.chat-sendbtn
           {:disabled (not ready?)
            :title (t :chat/send)
            :on-click (fn [_] (submit!))}
           [icons/icon :send]]]
         ;; after the field in the DOM (drawn above it): a list put BEFORE it
         ;; remounted the field as it opened — the text and the focus lost
         (when open?
           [complete/options {:id "chat-complete" :class "chat-complete" :label (t :chat/complete-label)
                              :rows rows :i i :pick! #(pick! o %)}])]))))

(def ^:private batch 5)

(defn- reviewable?
  "A link card can only be accepted once both its topics exist; a topic of
   a kind the ontology lacks, once that type joins it."
  [kg {:keys [card data waits-type waits-relation]}]
  (cond
    waits-type (some? (profile/node-type-of (fold/profile kg) (keyword waits-type)))
    waits-relation (and (some? (profile/relation (fold/profile kg) (keyword waits-relation)))
                        (get-in kg [:concepts (:from data)]) (get-in kg [:concepts (:to data)]))
    (not= :edge card) true
    :else (and (get-in kg [:concepts (:from data)]) (get-in kg [:concepts (:to data)]))))

(defn- keyed
  "[[key card] …]: a card's React key is what it is ABOUT, never its place — one
   that moves up as the first is accepted stays the same element, or its buttons
   would come anew and rest (loretile.final). Two about the same: numbered."
  [cs]
  (let [about (mapv (fn [{:keys [card data]}] (str card (or (:id data) (hash data)) (:from data) (:to data))) cs)]
    (map-indexed (fn [i c] [(str (about i) "/" (count (filter #{(about i)} (take i about)))) c]) cs)))

(defn- cards-panel []
  (let [kg (store/kg)
        ;; another graph's topics are not in this fold — show its pile as is,
        ;; the buttons refuse anyway
        ;; the guided «Your course» step is pinned above the pile, never
        ;; buried five-at-a-time behind the drafts it waits for
        pinned (filter pinned? @cards)
        pile (remove pinned? @cards)
        ready (if (foreign?) pile (filter #(reviewable? kg %) pile))
        waiting (- (count pile) (count ready))
        ;; five at a time — a refused one stays in its place and is not one of them
        shown (map first (take-while #(< (second %) batch) (map vector ready (reductions + 0 (map #(if (:refused %) 0 1) ready)))))
        total (+ @decided (count @cards))]
    [:div.cards
     ;; the review counter counts cards
     (when (pos? total)
       [:<>
        [:h3 (t :chat/reviewed {"{d}" @decided "{n}" total})]
        [:div.bar [:div {:style {:width (str (* 100 (/ @decided (max 1 total))) "%")}}]]])
     (when (foreign?)
       [:div.card-foreign
        (t :chat/cards-other-graph {"{title}" (store/graph-title @graph)})
        [:button {:on-click #(store/switch-graph! @graph)} (t :chat/switch-graph)]])
     (when-not @onto [gaps-card])
     ;; a document of 180 topics is not reviewed five at a time: one tap per
     ;; KIND — every topic (with its ticked drafts), then every link whose
     ;; topics exist; each still goes through the guard, a refusal stays as
     ;; a refused card (business dogfood 2026-10-15: 300 cards, 18 minutes)
     (when-not (foreign?)
       ;; a card the author must look at — a possible duplicate, an inference,
       ;; the model unsure — is never accepted in bulk (`flagged?`)
       (let [flagged? #(flagged? kg %)
             kind (fn [k] (filter #(and (= k (:card %)) (not (:refused %))) ready))
             topics (remove flagged? (concat (kind :concept) (kind :type)))
             links (remove flagged? (concat (kind :edge) (kind :relation)))
             held (count (filter flagged? (concat (kind :concept) (kind :type) (kind :edge) (kind :relation))))]
         (when (or (> (count topics) 1) (> (count links) 1) (pos? held))
           [:div.accept-all
            (when (> (count topics) 1)
              [final/button :button.accept-all-topics {:on-click #(accept-all! topics)}
               (if (:ontology-graph? kg) (t :chat/accept-all-types {"{n}" (count topics)}) (i18n/tk (fold/graph-kind kg) :chat/accept-all-topics {"{n}" (count topics)}))])
            (when (> (count links) 1)
              [final/button :button.accept-all-links {:on-click #(accept-all! links)}
               (t (if (:ontology-graph? kg) :chat/accept-all-relations :chat/accept-all-links) {"{n}" (count links)})])
            (when (pos? held) [:span.muted.accept-all-held (t :chat/accept-all-held {"{n}" held})])])))
     (for [c pinned] ^{:key (get-in c [:data :id])} [card-with-why c])
     (for [[k c] (keyed shown)] ^{:key k} [card-with-why c])
     (when (> (count ready) (count shown))
       [:p.muted.more (t :chat/more-cards {"{n}" (- (count ready) (count shown))})])
     (when (pos? waiting)
       [:p.muted.more (i18n/tk (fold/graph-kind kg) :chat/links-waiting {"{n}" waiting})])]))

(defn- part-segs
  "One segment per part: read ✓, being read, failed (its error in the title),
   waiting — a part a reload cut short reads as waiting."
  [parts]
  (let [n (count parts)]
    [:ol.progress-parts {:aria-label (t :chat/parts-list)}
     (for [[j {:keys [status error] :as p}] (map-indexed vector parts)
           :let [status (if (#{:done :reading :failed} status) status :waiting)
                 label (t (case status :done :chat/part-status-done :reading :chat/part-status-reading
                            :failed :chat/part-status-failed :chat/part-status-waiting)
                          {"{part}" (part-label (assoc p :i j :n n)) "{error}" error})]]
       ^{:key j} [:li {:class (name status) :title label :aria-label label}
                  (str (inc j) (when (= :done status) " ✓"))])]))

(defn- head-line [fname pages n]
  (str fname " · " (if pages (str pages (t :chat/pages-suffix)) (t :chat/parts-count {"{n}" n}))))

(defn- reading-card
  "A long document's reading that stopped before its last part (a reload,
   Stop, an error): its parts as they stand, and — in the graph it belongs
   to — continue from the first unread part, re-read the failed ones; in
   another graph, open that one. Dismissing forgets it (the cards stay)."
  []
  (let [{:keys [graph name pages parts]} @reading
        n (count parts) unread (unread-parts parts) failed (unread-parts parts :failed)]
    [:div.reading-resume {:role "group" :aria-label (t :chat/resume-title)}
     [:span.card-tag.progress-head (head-line name pages n)]
     [:div.muted (t :chat/resume-title) " · "
      (t :chat/resume-read {"{i}" (- n (count unread) (count failed)) "{n}" n})]
     [part-segs parts]
     [:div.row
      (if (= graph @store/current)
        [:<>
         (when (seq unread)
           [:button.primary.resume-go {:on-click #(continue-reading! false)}
            (t :chat/resume-from {"{i}" (inc (first unread)) "{n}" n})])
         (when (seq failed)
           [:button.resume-failed {:on-click #(continue-reading! true)}
            (t :chat/resume-failed {"{n}" (count failed)})])]
        [:button.primary.resume-open {:on-click #(store/switch-graph! graph)}
         (t :chat/resume-open {"{title}" (store/graph-title graph)})])
      [:button.resume-drop {:on-click #(reset! reading nil)} (t :chat/resume-dismiss)]]]))

(def tool-keys {"read-part" :chat/run-tool-read "merge" :chat/run-tool-merge "link" :chat/run-tool-link "settle" :chat/run-tool-settle})

(defn call-words
  "A tool call's input and result (sessions.clj's model-readable summary) in the reader's words."
  [{:keys [input result]}]
  (let [[_ c x qs d] (re-find #"^(\d+) candidates, (\d+) contradictions(?:, (\d+) questions)?(?:, (\d+) references dropped)?$" (str result))
        [_ m] (re-find #"^(\d+) merged$" (str result))
        [_ l] (re-find #"^(\d+) links$" (str result))
        [_ gx ga] (re-find #"^(\d+) contradictions with the graph, (\d+) questions asked$" (str result))
        [_ o] (re-find #"^(\d+) open candidates$" (str input))
        [_ pairs] (re-find #"^(\d+) pairs$" (str input))
        [_ err] (re-find #"^error: (.*)$" (str result))]
    (str (cond o (t :chat/run-merge-input {"{n}" o}) pairs (t :chat/run-link-input {"{n}" pairs}) gx "" :else input)
         (cond c (str " → " (t :chat/run-result-part {"{c}" c "{x}" x})
                      (when (and qs (pos? (js/parseInt qs))) (str " · " (t :chat/run-result-questions {"{n}" qs})))
                      (when d (str " · " (t :chat/run-result-dropped {"{n}" d}))))
               m (str " → " (t :chat/run-result-merge {"{n}" m}))
               l (str " → " (t :chat/run-result-links {"{n}" l}))
               gx (t :chat/run-result-settle {"{x}" gx "{q}" ga})
               err (str " → " (t :chat/error-prefix) err)
               (seq result) (str " → " result)))))

(defn transcript-view
  "The session's transcript, folded: its turns, under each its steps (units
   of text, time) and their tool calls (what went in, what came back)."
  [session]
  (r/with-let [turns (r/atom nil)
               _ (p/then (session! {:op "transcript" :session session}) #(reset! turns (:turns %)))]
    (cond
      (nil? @turns) [:p.muted (t :ui/palette-loading)]
      (empty? @turns) [:p.muted (t :chat/run-transcript-empty)]
      :else
      [:ol.run-transcript
       (for [{:keys [id message steps]} @turns]
         ^{:key id}
         [:li [:details
               [:summary (if (= "merge" message) (t :chat/run-merge) message)]
               [:ul
                (for [{sid :id :keys [status calls] :as st} steps]
                  ^{:key sid}
                  [:li (t :chat/run-step {"{status}" (i18n/enum-label "run-state" (keyword (or status "done")))
                                          "{in}" (get st :tokens-in 0) "{out}" (get st :tokens-out 0) "{ms}" (get st :duration 0)})
                   [:ul (for [[i {:keys [tool] :as c}] (map-indexed vector calls)]
                          ^{:key i} [:li [:code (if-let [k (tool-keys tool)] (t k) tool)] " " (call-words c)])]])]]])])))

(defn- upload-card
  "The file going up to the server's file store: its name and how much of it."
  []
  (let [{:keys [name sent total]} @uploading
        pct (if (pos? total) (js/Math.round (* 100 (/ sent total))) 0)]
    [:div.run-card.upload-card
     [:span.card-tag.progress-head (str name)]
     [:progress.upload-progress {:max 100 :value pct :aria-label (t :chat/upload-progress {"{pct}" pct})}]
     [:p.run-line {:role "status" :aria-live "polite"} (t :chat/upload-progress {"{pct}" pct})]]))

(defn- run-estimate-card
  "What a server read will cost, asked before it starts: parts, units of
   text, the share of what is left of today's limit — Start or Cancel."
  []
  (let [{{:keys [parts tokens share refusal]} :estimate docs :docs} @run-estimate]
    [:div.run-card.run-estimate
     [:span.card-tag.progress-head (str/join ", " (map :name docs))]
     [:p.run-line (t :chat/run-estimate {"{parts}" parts "{tokens}" (fmt-n (or tokens 0))})
      (when share (str " " (t :chat/run-estimate-share {"{pct}" (max 1 (js/Math.round (* 100 share)))})))]
     (when refusal [:p.card-why (t :chat/run-too-big)])
     [:div.row
      (when-not refusal [final/button :button.primary.run-go {:on-click start-run!} (t :chat/run-go)])
      [:button.run-cancel {:on-click cancel-run!} (t :chat/cancel)]]]))

(defn- run-card
  "The sitting's server run: its documents, parts read of all, candidates so
   far, why it waits or failed, Stop while it runs, Resume once it stopped,
   the transcript folded; dismissed once it ended. Only its line is announced."
  []
  (r/with-let [open? (r/atom false)]
    (let [{:keys [session title state parts done candidates error resumable]} @run]
      [:div.run-card
       [:span.card-tag.progress-head (str title)]
       [:div.run-line {:role "status" :aria-live "polite"}
        (str (i18n/enum-label "run-state" (keyword (or state "queued"))) " · "
             (t :chat/run-progress {"{done}" (or done 0) "{n}" (or parts "…") "{c}" (or candidates 0)})
             (when-let [w (run-why error)] (str " · " w)))]
       [:div.row
        (when-not (ended? state)
          [:button.stop.run-stop {:on-click stop-run!} (t :chat/stop)])
        (when (and (ended? state) resumable)
          [:button.run-resume {:on-click resume-run!} (t :chat/run-resume)])
        [:button.run-transcript-btn {:on-click #(swap! open? not) :aria-expanded @open?} (t :chat/run-transcript)]
        ;; its transcript page: the conversation and the trajectory (loretile.trajectory)
        [:a.btn.run-trajectory {:href (str "#/sessions/" (js/encodeURIComponent session))} (t :chat/traj-open)]
        ;; a toggle: one label, its state in aria-pressed (and the look of a pressed chip)
        [:button.run-keep {:on-click keep-run! :aria-pressed (boolean (:kept @run)) :class (when (:kept @run) "on")} (t :chat/run-keep)]
        (when (ended? state)
          [:button.run-dismiss {:on-click #(reset! run nil)} (t :chat/resume-dismiss)])]
       (when @open? ^{:key session} [transcript-view session])])))

(defn- card-with-why
  "A card, and when the server refused its accept, why — under it, in the
   banner's words (never in the banner too)."
  [c]
  ;; a session's card is found by its candidate (the transcript page's chips open it)
  [:div.card-slot {:data-candidate (:candidate c)}
   [card-view c]
   ;; a stale one says it on itself (card-view :change)
   (when-let [err (when-not (stale? c) (:refused c))]
     [:p.card-refused {:role "note"}
      (or (some-> @store/error-words (apply [err])) (t :chat/card-refused))])])

(defn- intake-progress
  "The progress card while a document is read: its name and size, one
   segment per part (read ✓, being read, failed — its error in the title —,
   waiting), the part's pages, step and seconds, what was found so far, Stop.
   Draft questions (no :parts) get segments from i/n."
  []
  (r/with-let [now (r/atom (js/Date.now))
               tick (js/setInterval #(reset! now (js/Date.now)) 1000)]
    (let [{:keys [i n step pages started found] fname :name :as pr} @progress
          kind (fold/graph-kind (store/kg))
          parts (or (not-empty (:parts pr))
                    (for [j (range n)] {:status (cond (< j i) :done (= j i) :reading :else :waiting)}))]
      [:div.intake-progress {:role "status" :aria-live "polite"}
       (when fname [:span.card-tag.progress-head (head-line fname pages n)])
       (when-let [s (:size pr)] [:div.muted.progress-size s])
       [part-segs (vec parts)]
       [:div.row
        [:span.progress-now
         (str (part-label pr) " · "
              (case step :edges (t :chat/step-links) :questions (t :chat/step-questions) :types (t :chat/step-types)
                    (i18n/tk kind :chat/step-topics)))
         (when started
           [:span.progress-secs {:aria-hidden "true"}
            (str " · " (t :chat/seconds {"{n}" (max 0 (quot (- @now started) 1000))}))])]
        (when (> n 1)
          [:button.stop {:on-click stop! :disabled @stop?} (t :chat/stop)])]
       (when-let [n (:accepted pr)]
         [:div.progress-auto (auto-tally n)])
       (when found
         [:div.progress-found
          (str (t :chat/found) " "
               (str/join " · " (for [[k w] [[:topics :chat/found-topics] [:links :chat/found-links] [:questions :chat/found-questions]
                                            [:types :chat/found-types] [:relations :chat/found-relations]]
                                     :when (contains? found k)]
                                 (str (i18n/tk kind w) " " (get found k)))))])])
    (finally (js/clearInterval tick))))

(defn chat-view []
  (fn []
      [:div.chat
       [:div.chat-head
        [:h2 {:class (when (= :min @size) "restore")
              :on-click (when (= :min @size) #(reset! size :normal))} (t :chat/title)]
        ;; a badge only where the assistant is not the author's own: the
        ;; interview, a learner's own graph. The model's name is an operator
        ;; setting (#/settings), not the header's (novice walk 2026-12-05)
        (cond
          @onto [:span.mode-badge.ontology (t :chat/mode-ontology)]
          (store/personal?) [:span.mode-badge.learner (t :guide/mode)])
        (when-not (llm/ready?) [:span.muted (t :chat/no-key)])
        (when (and (seq @msgs) (llm/ready?)) [context-meter])
        ;; the sitting's own model, quietly; a click opens the palette's model view
        (when-let [c @llm/choice]
          [:button.chat-model {:title (t :chat/model-this) :on-click #(palette/open-at! :model)} (llm/choice-label c)])
        ;; kintale .ptools: new / model / max / close, icon-only
        [:span.ptools
         ;; what was tried, for colleagues to see: a conversation on the node in view, else the graph
         (when (and (shareable?) (not @busy))
           [:button.rbtn.sm.pt-share {:title (t :chat/share) :aria-label (t :chat/share) :on-click #(share!)}
            [icons/icon :chat]])
         (when (seq @msgs)
           [:button.rbtn.sm.pt-new {:title (t :chat/new-conversation) :aria-label (t :chat/new-conversation)
                                    ;; undecided cards: ask, never shelve them silently
                                    :on-click #(if (seq @cards) (swap! confirm-new not) (new-conversation!))}
            [icons/icon :pencil]])
         [:a.rbtn.sm.pt-model {:title (t :chat/settings) :aria-label (t :chat/settings) :href "#/settings"}
          [icons/icon :gear]]
         [:button.rbtn.sm.pt-min {:title (t :chat/minimize) :aria-label (t :chat/minimize)
                                  :on-click #(swap! size (fn [s] (if (= s :min) :normal :min)))}
          [icons/icon :minus]]
         [:button.rbtn.sm.pt-max {:title (if (= @size :max) (t :chat/restore) (t :chat/maximize))
                                  :aria-label (t :chat/maximize)
                                  :on-click #(swap! size (fn [s] (if (= s :max) :normal :max)))}
          [icons/icon (if (= @size :max) :restore :expand)]]
         [:button.rbtn.sm.pt-close {:title (t :chat/close) :aria-label (t :chat/close)
                                    :on-click #(set! js/location.hash "#/")}
          [icons/icon :close]]]]
       (when (and @confirm-new (seq @cards))
         [:div.confirm-new
          [:span (t :chat/new-with-cards {"{n}" (count @cards)})]
          [:div.row
           [:button.primary.keep {:on-click #(do (reset! confirm-new false) (new-conversation!))} (t :chat/keep-for-later)]
           [final/button :button.drop-rest {:on-click #(do (reset! confirm-new false) (discard-all!) (new-conversation!))} (t :chat/discard-rest)]
           [:button {:on-click #(reset! confirm-new false)} (t :chat/cancel)]]])
       [:div.msgs
        ;; an empty sitting says what it is for (UX review 2026-10-02 #8)
        (when (and (empty? @msgs) (empty? @cards) (not @busy))
          [:div.msg.msg-llm.chat-lead (i18n/tk (fold/graph-kind (store/kg)) :chat/lead)
           ;; the interview door (2026-11-20): nothing open, no document yet —
           ;; the graph can be built by talking (types, then content)
           (when (and (nothing-open?) (llm/ready?) (not @onto))
             [:div.row
              [:button.primary.interview-door {:on-click #(start-ontology-interview! @store/current)}
               [icons/icon :chat] (t :chat/interview-door)]])])
        (let [ctx (surface-ctx surfaces act! true)]
          ;; what a compaction replaced is shown under its summary («Show them»)
          (for [[i m] (map-indexed vector @msgs) :when (not (:compacted m))]
            ^{:key i} [msg-view ctx m]))
        [start-choice]
        (when @busy
          ;; a document's parts get the bar; a message, the working line
          (if (let [{:keys [n from]} @progress] (or from (> n 1))) [intake-progress] [tools/working :chat/thinking]))
        ;; a reading that stopped before its last part: continue it (gone with its graph)
        (when (and (not @busy) @reading (store/graph-on-device? (:graph @reading))) [reading-card])
        ;; a run on the server: its progress, Stop, its transcript
        (when @run [run-card])
        (when @run-estimate [run-estimate-card])
        (when @uploading [upload-card])]
       (when (or (seq @cards) (seq (fold/cq-gaps (store/kg))) (seq (sync/addon-problems @store/current))) [cards-panel])
       (when-let [d @doc]
         [:div.doc-chip
          [icons/icon :clip]
          [:span.card-tag (str (:name d) (when (:pages d) (str " · " (:pages d) (t :chat/pages-suffix))))]
          [:button.btn {:title (t :chat/remove-file) :on-click #(reset! doc nil)} "✕"]])
       ;; ONE rounded box holds the field and its controls, the way
       ;; kintale's composer does — attach beside send, inside the border
       [composer {:ready? (llm/ready?)}]]))
