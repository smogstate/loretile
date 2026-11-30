(ns loretile.server.patch
  "Writes from outside in plain JSON (Denis 2026-11-30: «client wants nodes
   and edges appended without knowing the fold or events»). A PATCH names
   nodes and edges; the server turns it into ONE `change` event — the one
   write path — judged by the graph's rules like an author's edit: stored
   whole or refused whole.

     {\"graph\": \"urn:lms:architecture:prod\",  the graph — in the body, never the URL: a
                                               queue message is a whole request
      \"id\": \"…\",                              the request id = the event id: a resend is skipped
      \"nodes\":  [{\"id\": \"join\", \"type\": \"concept\", \"title\": \"JOIN\", …}],
      \"edges\":  [{\"from\": \"group-by\", \"relation\": \"requires\", \"to\": \"join\"}],
      \"remove\": {\"nodes\": [\"x\"], \"edges\": [{\"from\": …, \"relation\": …, \"to\": …}]},
      \"base\":   1240,                           optional: refused (409) when the graph moved past it
      \"propose\": true,                          optional: as proposals for an author to review
      \"create\": {\"title\": \"…\", \"ontology\": \"learning\"}}   optional: the graph is new

   A node's fields MERGE into it (null removes one); a node or edge named is
   in the graph (status accepted, as an author's accept writes it). Values of
   `name-props` become keywords; everything else stays as JSON gave it.
   POST /api/patch (main.clj) and MCP's `change` (mcp.clj)."
  (:require [clojure.string :as str]
            [loretile.fold :as fold]
            [loretile.schema :as schema]
            [loretile.server.graphs :as graphs]))

(def name-props
  "Node and edge properties whose values are names — keywords in an op,
   strings in JSON. `type` is the node's `kind`."
  #{:kind :is :status :level :origin :provenance})

(defn- props [m]
  (into {} (for [[k v] m] [k (if (and (name-props k) (string? v)) (keyword v) v)])))

(defn- id? [x] (and (string? x) (not (str/blank? x))))
(defn- edge? [e] (and (map? e) (id? (:from e)) (id? (:relation e)) (id? (:to e))))

(defn problem
  "Why `p` (keywordized JSON) is no patch, or nil."
  [{:keys [nodes edges remove] :as p}]
  (cond
    (not (every? #(and (map? %) (id? (:id %))) nodes)) "every node needs an \"id\""
    (not (every? edge? edges)) "every edge needs \"from\", \"relation\" and \"to\""
    (not (every? id? (:nodes remove))) "remove.nodes holds node ids"
    (not (every? edge? (:edges remove))) "every removed edge needs \"from\", \"relation\" and \"to\""
    (and (empty? nodes) (empty? edges) (empty? (:nodes remove)) (empty? (:edges remove)) (nil? (:create p)))
    "nothing to change: nodes, edges or remove"))

(defn ->ops
  "A patch's ops, always the same for the same patch: edge removals, nodes,
   edges, node removals."
  [{:keys [nodes edges remove propose]}]
  (let [status (if propose {:status :proposed :provenance :inferred-from-data} {:status :accepted})]
    (vec (concat
          (for [{:keys [from relation to]} (:edges remove)] [:edge-remove from (keyword relation) to])
          (for [{:keys [id type] :as n} nodes]
            [:node-set id (merge status (props (cond-> (dissoc n :id :type) type (assoc :kind type))))])
          (for [{:keys [from relation to] :as e} edges]
            [:edge-set from (keyword relation) to (merge status (props (dissoc e :from :relation :to)))])
          (for [id (:nodes remove)] [:node-remove id])))))

(defn creation
  "The ops that start a graph titled `title` on `ontology` — \"learning\"
   (default), \"ontology\" (it describes types), or an ontology graph's URN
   (a copy of its vocabulary, `fold/ontology-copy-op`) — or {:error …}.
   Read BEFORE the new graph's lock: it reads the ontology graph."
  [title ontology]
  (let [ontology (if (str/blank? ontology) "learning" ontology)
        o (when-not (#{"learning" fold/types-ontology} ontology) (graphs/kg-of ontology))
        copy (when o (fold/ontology-copy-op (:kg o) ontology (:last-id o)))]
    (cond
      (str/blank? title) {:error "a new graph needs a title"}
      (and (not (#{"learning" fold/types-ontology} ontology)) (nil? o)) {:error (str "no graph " ontology " on this server")}
      (and o (nil? copy)) {:error (str ontology " is not a whole ontology yet: it needs at least one type, and no problems")}
      :else (cond-> [[:graph-set (cond-> {:title title} (= fold/types-ontology ontology) (assoc :ontology ontology))]]
              copy (conj copy)))))

(defn apply!
  "Patch `p` (keywordized JSON: its :graph, its :id — the event's) written by
   `actor` → [status body]: 200 {:stored true|false :head :seq} (false: this id
   was stored before — a resend), or an error {:error :detail? :event?} with
   400 (no patch), 404 (no such graph, no `create`), 409 (the URN taken, the
   id reused for another patch, the graph past `base`), 410 (deleted), 422
   (the graph's rules refused it: nothing stored)."
  [p actor]
  (let [p (if (map? p) p {})
        {gid :graph id :id} p
        made (when-let [{:keys [title ontology]} (:create p)] (creation title ontology))]
    (cond
      (not (schema/graph-id? gid)) [400 {:error "\"graph\" names the graph by its URN: urn:<namespace>:<name>[:<name>…]"}]
      (problem p) [400 {:error (problem p)}]
      (not (id? id)) [400 {:error "a patch needs an \"id\": the request's own id, so a resend is never stored twice"}]
      (and (:base p) (not (integer? (:base p)))) [400 {:error "base is an event count"}]
      (:error made) [400 made]
      :else
      (let [now (System/currentTimeMillis)
            exists? (some? (graphs/kg-of gid))
            ops (vec (concat (when-not exists? made) (->ops p)))
            e {:ev/id id :ev/ns gid :ev/actor actor :ev/ts now :ev/recorded now :ev/type :change :ops ops}
            r (cond
                (and (not exists?) (nil? made) (not (graphs/deleted? gid))) {:status 404 :error (str "no graph " gid " — send \"create\" to start it")}
                (empty? ops) {:status 400 :error "nothing to change"}
                ;; a resend of a patch that CREATED the graph comes after it exists:
                ;; the same patch is either form
                :else (graphs/patch! gid e (:base p) (not exists?)
                                     (let [plain (->ops p) whole (vec (concat made plain))]
                                       #(or (= % plain) (= % whole)))))]
        (cond
          (:duplicate r) [200 {:stored false :head (:head r) :seq (:seq r)}]
          (:error r) [(or (:status r) 422) (cond-> {:error (let [x (:error r)] (if (map? x) (:error x) x))}
                                             (map? (:error r)) (assoc :detail (:detail (:error r)))
                                             (:event r) (assoc :event (:event r))
                                             (:head r) (assoc :head (:head r)))]
          :else [200 {:stored true :head (:head r) :seq (:seq r)}])))))
