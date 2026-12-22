(ns loretile.server.galaxies
  "GALAXIES (wiki/Big-Graphs.md § Galaxies): a graph's topics grouped into
   communities of densely linked topics by their accepted edges (`grounded-in`
   aside, direction ignored) — the whole picture of a graph the browser only
   holds a window of.

   The algorithm is LOUVAIN (Blondel et al. 2008): every node moves to the
   neighbouring community that gains the most modularity, pass after pass;
   then each community becomes one node and it goes again, until a level moves
   nothing. Not label propagation: on a sparse, fairly random graph (the
   generated test graph, and much of a real one) it either floods one label
   over the whole giant component or stops at thousands of tiny groups, and
   which depends on the order of ties more than on the links. Louvain's groups
   are those denser inside than chance, its levels coarsen by themselves to
   tens or hundreds of groups, and on a planted partition it finds the planted
   groups. O(edges) a pass, a few passes a level, each level far smaller than
   the one before. Deterministic: nodes are visited in one fixed order (by the
   hash of their id) and a node moves only on a strictly better gain, the first
   such community in that order winning — the same graph state, the same
   galaxies.

   Memory: primitive arrays only — ids as 64-bit hashes (`id-hash`), the edges
   as int arrays (CSR), Louvain's state as int and double arrays (≈ 60 bytes a
   topic and 20 an edge while it runs); the id strings are held while it runs,
   for the hubs' names. What is kept afterwards (graphs/galaxies, under the
   cache budget): the galaxies, their hubs and borders, and per topic its
   hash, galaxy and degree (16 bytes) and its id's bytes — «which galaxy is
   this topic in» (`here`) and a galaxy's members (`view`)."
  (:require [loretile.server.projection :as proj])
  (:import (java.sql ResultSet)
           (java.util ArrayList Arrays HashMap)))

(set! *warn-on-reflection* true)
(set! *unchecked-math* :warn-on-boxed)

(defn id-hash
  "64-bit FNV-1a over `s`'s chars: a topic's id as a primitive. ponytail: two
   ids of one graph with the same hash (≈ 1 in 10^7 for two million topics)
   count as one topic here; a collision-free id table when that matters."
  ^long [^String s]
  (let [n (.length s)]
    (loop [i 0 h -3750763034362895579]
      (if (< i n)
        (recur (inc i) (* (bit-xor h (long (int (.charAt s i)))) 1099511628211))
        h))))

;; --- the graph as arrays --------------------------------------------------------

(defn- int-list ^ints [^ArrayList xs]
  (let [a (int-array (.size xs))] (dotimes [i (.size xs)] (aset a i (int (.get xs i)))) a))

(defn input
  "Topics `ids` (strings), each one's type `kinds` (strings or nil) and the
   links `edges` ([from to] of ids; ends that are not topics left out) as
   arrays: {:n :ids (by hash) :hashes (sorted) :kind (index into :kinds)
   :kinds :src :dst :m}. Topic i is the one whose hash is hashes[i]."
  [ids kinds edges]
  (let [ids (vec ids) n (count ids) kinds (vec (take n kinds))
        hashes (long-array n)]
    (dotimes [i n] (aset hashes i (id-hash (ids i))))
    (Arrays/sort hashes)
    (let [ord (object-array n) kind (int-array n) kind-ix (HashMap.) kind-names (ArrayList.)]
      (dotimes [i n]
        (let [p (Arrays/binarySearch hashes (id-hash (ids i)))
              k (nth kinds i nil)]
          (aset ord p (ids i))
          (aset kind p (int (if (nil? k)
                              -1
                              (or (.get kind-ix k)
                                  (let [x (.size kind-names)] (.add kind-names k) (.put kind-ix k (int x)) x)))))))
      (let [src (ArrayList.) dst (ArrayList.)]
        (doseq [[f t] edges]
          (let [a (Arrays/binarySearch hashes (id-hash f)) b (Arrays/binarySearch hashes (id-hash t))]
            (when (and (>= a 0) (>= b 0)) (.add src a) (.add dst b))))
        {:n n :ids ord :hashes hashes :kind kind :kinds (vec kind-names)
         :src (int-list src) :dst (int-list dst) :m (.size src)}))))

(defn- canonical!
  "Links `src`/`dst` (their first `m`) sorted by (src, dst), in place: the
   clustering's input in ONE order whatever order the database returned the
   rows in — an index added or a plan changed must never change the
   galaxies (2026-12-19: an index on links' targets did)."
  [^ints src ^ints dst m]
  (let [m (long m) packed (long-array m)]
    (dotimes [i m] (aset packed i (bit-or (bit-shift-left (long (aget src i)) 32) (long (aget dst i)))))
    (Arrays/sort packed)
    (dotimes [i m]
      (let [x (aget packed i)]
        (aset src i (int (unsigned-bit-shift-right x 32)))
        (aset dst i (int (bit-and x 0xFFFFFFFF)))))))

(defn read-input
  "`input` for graph `graph` read off the projection: its current topics and
   accepted links, streamed — no row kept, only the arrays, the links in
   canonical order (`canonical!`). Call under the graph's lock (one state)."
  [db graph]
  (let [ids (ArrayList.) kinds (ArrayList.)]
    (proj/each-row! db (fn [^ResultSet rs]
                         (.add ids (.getString rs 1))
                         (.add kinds (some-> (.getString rs 2) (subs 1))))   ; stored as ":kind"
                    ;; records (E8: `reviewed` «record») are what happened, not the graph's shape: left out
                    "SELECT id, json_extract(data, '$.kind') FROM nodes WHERE graph=? AND class='concepts' AND to_seq IS NULL AND reviewed IS NOT 'record'" graph)
    (let [{:keys [n ^longs hashes] :as in} (input ids kinds nil)
          k (int-array 1)
          _ (proj/each-row! db (fn [^ResultSet rs] (aset k 0 (.getInt rs 1)))
                            "SELECT count(*) FROM edges WHERE graph=? AND to_seq IS NULL AND status='accepted' AND type<>'grounded-in'" graph)
          m (aget k 0)
          src (int-array m) dst (int-array m)
          _ (aset k 0 0)]
      (proj/each-row! db (fn [^ResultSet rs]
                           (let [a (Arrays/binarySearch hashes (id-hash (.getString rs 1)))
                                 b (Arrays/binarySearch hashes (id-hash (.getString rs 2)))
                                 e (aget k 0)]
                             (when (and (>= a 0) (>= b 0) (< e m))
                               (aset src e a) (aset dst e b) (aset k 0 (unchecked-inc-int e)))))
                      "SELECT \"from\", \"to\" FROM edges WHERE graph=? AND to_seq IS NULL AND status='accepted' AND type<>'grounded-in'" graph)
      (canonical! src dst (aget k 0))
      (assoc in :src src :dst dst :m (aget k 0) :n n))))

(defn- csr
  "The undirected graph of `n` nodes over edge list `src`/`dst` (`m` long):
   each edge both ways, weight 1 (a pair linked by two relations: twice), a
   link of a topic to itself dropped. {:n :off :adj :w :self}."
  [^long n ^ints src ^ints dst ^long m]
  (let [deg (int-array n) off (int-array (inc n))]
    (dotimes [e m]
      (let [s (aget src e) d (aget dst e)]
        (when (not= s d) (aset deg s (unchecked-inc-int (aget deg s))) (aset deg d (unchecked-inc-int (aget deg d))))))
    (dotimes [i n] (aset off (inc i) (unchecked-add-int (aget off i) (aget deg i))))
    (let [adj (int-array (aget off n)) pos (Arrays/copyOf off (int n))]
      (dotimes [e m]
        (let [s (aget src e) d (aget dst e)]
          (when (not= s d)
            (aset adj (aget pos s) d) (aset pos s (unchecked-inc-int (aget pos s)))
            (aset adj (aget pos d) s) (aset pos d (unchecked-inc-int (aget pos d))))))
      {:n n :off off :adj adj :w (doto (int-array (alength adj)) (Arrays/fill (int 1))) :self (double-array n)})))

;; --- Louvain ---------------------------------------------------------------------

(def ^:private max-passes 10)   ; a level's local moving stops here at the latest
(def ^:private max-levels 12)

(defn- move!
  "Local moving: each node's community (a node index), every node starting
   alone — or in its community of `start`. A pass visits nodes 0..n-1; it
   stops after a pass that moves fewer than one node in 10 000, or after
   `max-passes`."
  ^ints [{:keys [^long n ^ints off ^ints adj ^ints w ^doubles self]} ^ints start]
  (let [k (double-array n) tot (double-array n) comm (if start (aclone start) (int-array n))
        acc (double-array n) touched (int-array n)]
    (dotimes [i n]
      (when-not start (aset comm i i))
      (let [s (double (loop [p (aget off i) s (aget self i)]
                        (if (< p (aget off (inc i))) (recur (inc p) (+ s (aget w p))) s)))
            c (aget comm i)]
        (aset k i s) (aset tot c (+ (aget tot c) s))))
    (let [m2 (double (areduce k i s 0.0 (+ s (aget k i))))]
      (when (pos? m2)
        (loop [pass 0]
          (let [moves (long (loop [i 0 moves 0]
                        (if (>= i n)
                          moves
                          (let [ki (aget k i) ci (aget comm i) end (aget off (inc i))
                                nt (long (loop [p (aget off i) nt 0]
                                     (if (>= p end)
                                       nt
                                       (let [j (aget adj p) c (aget comm j)]
                                         (if (== j i)
                                           (recur (inc p) nt)
                                           (let [fresh (zero? (aget acc c))]
                                             (aset acc c (+ (aget acc c) (aget w p)))
                                             (when fresh (aset touched nt c))
                                             (recur (inc p) (if fresh (inc nt) nt))))))))
                                _ (aset tot ci (- (aget tot ci) ki))
                                f (/ ki m2)
                                best-c (long (loop [t 0 bc ci bg (- (aget acc ci) (* (aget tot ci) f))]
                                         (if (>= t nt)
                                           bc
                                           (let [c (aget touched t) g (- (aget acc c) (* (aget tot c) f))]
                                             (if (> g bg) (recur (inc t) c g) (recur (inc t) bc bg))))))]
                            (aset tot best-c (+ (aget tot best-c) ki))
                            (aset comm i (int best-c))
                            (dotimes [t nt] (aset acc (aget touched t) 0.0))
                            (recur (inc i) (if (== best-c ci) moves (inc moves)))))))]
            (when (and (> moves (quot n 10000)) (< pass (dec (long max-passes))))
              (recur (inc pass)))))))
    comm))

(defn- renumber!
  "Communities numbered 0..k-1 in the order nodes first name them; → k."
  ^long [^ints comm]
  (let [n (alength comm) ix (int-array n -1)]
    (loop [i 0 k 0]
      (if (>= i n)
        k
        (let [c (aget comm i) x (aget ix c)]
          (if (neg? x)
            (do (aset ix c (int k)) (aset comm i (int k)) (recur (inc i) (inc k)))
            (do (aset comm i x) (recur (inc i) k))))))))

(defn- aggregate
  "Graph `g` with each community of `comm` (0..k-1) one node: links between
   two communities summed, links inside one its self weight."
  [{:keys [^long n ^ints off ^ints adj ^ints w ^doubles self]} ^ints comm ^long k]
  (let [moff (int-array (inc k)) mem (int-array n)]
    (dotimes [i n] (let [c (inc (aget comm i))] (aset moff c (unchecked-inc-int (aget moff c)))))
    (dotimes [c k] (aset moff (inc c) (unchecked-add-int (aget moff (inc c)) (aget moff c))))
    (let [pos (Arrays/copyOf moff (int k))]
      (dotimes [i n] (let [c (aget comm i)] (aset mem (aget pos c) i) (aset pos c (unchecked-inc-int (aget pos c))))))
    (let [noff (int-array (inc k)) nadj (int-array (alength adj)) nw (int-array (alength adj)) nself (double-array k)
          acc (int-array k) touched (int-array k)]
      (loop [cu 0 out 0]
        (if (>= cu k)
          {:n k :off noff :adj (Arrays/copyOf nadj (int out)) :w (Arrays/copyOf nw (int out)) :self nself}
          (let [nt (long (loop [q (aget moff cu) nt 0]
                     (if (>= q (aget moff (inc cu)))
                       nt
                       (let [i (aget mem q)]
                         (aset nself cu (+ (aget nself cu) (aget self i)))
                         (recur (inc q)
                                (long (loop [p (aget off i) nt nt]
                                  (if (>= p (aget off (inc i)))
                                    nt
                                    (let [cv (aget comm (aget adj p))]
                                      (cond
                                        (== cv cu) (do (aset nself cu (+ (aget nself cu) (aget w p))) (recur (inc p) nt))
                                        (zero? (aget acc cv)) (do (aset acc cv (aget w p)) (aset touched nt cv) (recur (inc p) (inc nt)))
                                        :else (do (aset acc cv (unchecked-add-int (aget acc cv) (aget w p))) (recur (inc p) nt))))))))))))]
            (dotimes [t nt]
              (let [cv (aget touched t)]
                (aset nadj (+ out t) cv) (aset nw (+ out t) (aget acc cv)) (aset acc cv 0)))
            (aset noff (inc cu) (int (+ out nt)))
            (recur (inc cu) (+ out nt))))))))

(defn louvain
  "Each node's community (0..k-1) in the CSR graph `g0`: the levels, then
   the nodes of `g0` moved once more between the final communities — a node
   folded into the wrong group early (a tie between a link inside and one
   across) goes back to the group it links to most."
  ^ints [g0]
  (let [n (long (:n g0)) assign (int-array n)]
    (dotimes [i n] (aset assign i i))
    (loop [g g0 level 0]
      (let [comm (move! g nil) k (renumber! comm)]
        (dotimes [i n] (aset assign i (aget comm (aget assign i))))
        (if (and (< k (long (:n g))) (< level (dec (long max-levels))))
          (recur (aggregate g comm k) (inc level))
          (let [r (move! g0 assign)] (renumber! r) r))))))

;; --- communities → galaxies ------------------------------------------------------

(def ^:private border-cap
  "How many of a galaxy's border topics in each neighbouring galaxy are named."
  20)

(def max-galaxies
  "At most this many galaxies: the smaller communities merged into the
   galaxy they link to most."
  150)

(defn- min-size
  "The smallest community kept as a galaxy of its own: 10 topics, or one in
   a thousand of the linked ones."
  ^long [^long linked]
  (max 10 (quot linked 1000)))

(defn- top-n
  "The `cap` keys of `m` ({k n}) with the highest counts, ties by key, as a map."
  [m cap]
  (into {} (take cap (sort-by (fn [[k v]] [(- (long v)) k]) m))))

(defn galaxies
  "The galaxies of `input` (`input` / `read-input`), topics as indexes of its
   :ids: {:galaxies [{:size :hubs [[i degree {slot n}] …] — its 50 topics with
   the most links, each with the galaxies it links out to — :kinds {kind n}
   :links [[i j n] …] — among those hubs}] — a galaxy's slot is its position —
   :bridges [[slot slot n] …] most first :unlinked n — topics with no link —
   :other n — in a group too small to keep that links to no kept galaxy — :gal
   int[] — each topic's slot, -1 unlinked, -2 other — :deg int[]}; each
   galaxy also :border [[slot n links int[] — its first `border-cap` topics by
   degree] …] — the topics outside it linked to it, by the galaxy they are in
   (slot = the galaxies' count: «other»), most first."
  [{:keys [^long n ^ints src ^ints dst ^long m ^ints kind kinds]}]
  (let [{:keys [^ints off ^ints adj] :as g0} (csr n src dst m)
        deg (int-array n)
        _ (dotimes [i n] (aset deg i (unchecked-subtract-int (aget off (inc i)) (aget off i))))
        comm (louvain g0)
        nc (inc (long (areduce comm i mx -1 (max mx (aget comm i)))))
        size (int-array nc)
        linked (loop [i 0 l 0] (if (>= i n) l (if (pos? (aget deg i))
                                                  (do (aset size (aget comm i) (unchecked-inc-int (aget size (aget comm i)))) (recur (inc i) (inc l)))
                                                  (recur (inc i) l))))
        ;; a small graph's biggest group is a galaxy all the same
        smallest (min (min-size linked) (long (areduce size c mx 1 (max mx (aget size c)))))
        kept (->> (range nc) (filter #(>= (aget size (int %)) smallest))
                  (sort-by (fn [c] [(- (aget size (int c))) c])) (take max-galaxies) vec)
        slot (int-array nc -1)
        _ (doseq [[s c] (map-indexed vector kept)] (aset slot (int c) (int s)))
        ;; the smaller communities go to the galaxy they link to most — again
        ;; for those linked only to one just placed — the rest to «other»
        _ (loop [round 0]
            (let [links (HashMap.)]
              (dotimes [i n]
                (let [c (aget comm i)]
                  (when (neg? (aget slot c))
                    (loop [p (aget off i)]
                      (when (< p (aget off (inc i)))
                        (let [s (aget slot (aget comm (aget adj p)))]
                          (when (>= s 0)
                            (let [key (+ (* c (long max-galaxies)) s)]
                              (.put links key (inc (long (or (.get links key) 0)))))))
                        (recur (inc p)))))))
              (let [best (reduce (fn [b [key w]]
                                   (let [key (long key) w (long w)
                                         c (quot key (long max-galaxies)) s (rem key (long max-galaxies))
                                         [bs bw] (get b c)]
                                     (if (or (nil? bw) (> w (long bw)) (and (== w (long bw)) (< s (long bs)))) (assoc b c [s w]) b)))
                                 {} links)]
                (doseq [[c [s]] best] (aset slot (int c) (int s)))
                (when (and (seq best) (< round 4)) (recur (inc round))))))
        g (count kept)
        gal (int-array n)
        _ (dotimes [i n] (aset gal i (int (cond (zero? (aget deg i)) -1
                                                 (neg? (aget slot (aget comm i))) -2
                                                 :else (aget slot (aget comm i))))))
        gsize (int-array g)
        nk (count kinds)
        kcount (int-array (* g (max 1 nk)))
        _ (dotimes [i n]
            (let [s (aget gal i)]
              (when (>= s 0)
                (aset gsize s (unchecked-inc-int (aget gsize s)))
                (when (>= (aget kind i) 0)
                  (let [x (+ (* s nk) (aget kind i))] (aset kcount x (unchecked-inc-int (aget kcount x))))))))
        ;; hubs: by degree, ties by index — one sort of primitives
        order (long-array n)
        _ (dotimes [i n] (aset order i (bit-or (bit-shift-left (- 2147483647 (aget deg i)) 32) i)))
        _ (Arrays/sort order)
        hubs (object-array g)
        _ (dotimes [s g] (aset hubs s (ArrayList.)))
        hub-pos (int-array n -1)
        _ (dotimes [x n]
            (let [i (int (bit-and (aget order x) 0xffffffff)) s (aget gal i)]
              (when (and (>= s 0) (< (.size ^ArrayList (aget hubs s)) 50))
                (aset hub-pos i (.size ^ArrayList (aget hubs s)))
                (.add ^ArrayList (aget hubs s) i))))
        ;; each galaxy's BORDER: the topics outside it linked to one of its
        ;; members, by the galaxy they are in (slot g: «other»), how many and
        ;; how many links; topics visited by degree, so the first `border-cap`
        ;; kept per neighbour are its best linked
        gx (inc g)
        bcount (long-array (* g gx)) bedges (long-array (* g gx))
        blist (HashMap.)
        stamp (int-array g -1)
        _ (dotimes [x n]
            (let [j (int (bit-and (aget order x) 0xffffffff)) t0 (aget gal j)]
              (when (or (>= t0 0) (== t0 -2))
                (let [t (if (>= t0 0) t0 g)]
                  (loop [p (aget off j)]
                    (when (< p (aget off (inc j)))
                      (let [s (aget gal (aget adj p))]
                        (when (and (>= s 0) (not= s t0))
                          (let [key (+ (* s gx) t)]
                            (aset bedges key (inc (aget bedges key)))
                            (when (not= (aget stamp s) j)
                              (aset stamp s j)
                              (aset bcount key (inc (aget bcount key)))
                              (when (<= (aget bcount key) (long border-cap))
                                (let [l (or (.get blist key) (let [l (ArrayList.)] (.put blist key l) l))]
                                  (.add ^ArrayList l j)))))))
                      (recur (inc p))))))))
        border (fn [^long s]
                 (->> (for [t (range gx) :let [key (+ (* s gx) (long t))] :when (pos? (aget bcount key))]
                        [t (aget bcount key) (aget bedges key) (int-list (.get blist key))])
                      (sort-by (fn [[t c]] [(- 0 (long c)) t])) vec))
        bridge (long-array (* g g))
        _ (dotimes [i n]
            (let [a (aget gal i)]
              (when (>= a 0)
                (loop [p (aget off i)]
                  (when (< p (aget off (inc i)))
                    (let [j (aget adj p) b (aget gal j)]
                      (when (and (< i j) (>= b 0) (not= a b))
                        (let [x (+ (* (min a b) g) (max a b))] (aset bridge x (inc (aget bridge x))))))
                    (recur (inc p)))))))
        detail (fn [^long s]
                 (let [hs (vec (aget hubs s))
                       ;; a hub's links to other galaxies, and the links among the hubs
                       outs (vec (for [i hs]
                                   (frequencies (for [p (range (aget off (int i)) (aget off (inc (int i))))
                                                      :let [b (aget gal (aget adj (int p)))]
                                                      :when (and (>= b 0) (not= b s))]
                                                  b))))
                       links (->> (for [i hs p (range (aget off (int i)) (aget off (inc (int i))))
                                        :let [j (aget adj (int p))]
                                        :when (and (< (long i) j) (== s (aget gal j)) (>= (aget hub-pos j) 0))]
                                    [i j])
                                  frequencies (map (fn [[[i j] c]] [i j c])) (sort-by (fn [[i j]] [i j])) vec)]
                   {:size (aget gsize s)
                    :hubs (mapv (fn [i out] [i (aget deg (int i)) (top-n out 20)]) hs outs)
                    :kinds (top-n (into {} (for [k (range nk) :let [c (aget kcount (+ (* s (long nk)) (long k)))] :when (pos? c)] [(kinds k) c])) 8)
                    :links links
                    :border (border s)}))]
    {:galaxies (mapv detail (range g))
     :bridges (->> (for [a (range g) b (range (inc (long a)) g) :let [c (aget bridge (+ (* (long a) g) (long b)))] :when (pos? c)] [a b c])
                   (sort-by (fn [[a b c]] [(- 0 (long c)) a b])) vec)
     :unlinked (- n (long linked))
     :other (count (filter #(== -2 (aget gal (int %))) (range n)))
     :gal gal
     :deg deg}))

(defn- pack
  "Ids as one UTF-8 byte array and offsets: a topic's id at a few bytes,
   not a String each (≈ 50 bytes more)."
  [^objects ids]
  (let [bs (java.io.ByteArrayOutputStream.) off (int-array (inc (alength ids)))]
    (dotimes [i (alength ids)]
      (.writeBytes bs (.getBytes (str (aget ids i)) java.nio.charset.StandardCharsets/UTF_8))
      (aset off (inc i) (.size bs)))
    {:bytes (.toByteArray bs) :off off}))

(defn- id-at ^String [{:keys [^bytes bytes ^ints off]} ^long i]
  (String. bytes (aget off i) (- (aget off (inc i)) (aget off i)) java.nio.charset.StandardCharsets/UTF_8))

(defn build
  "What graphs/galaxies keeps for a graph state: `galaxies` with ids for
   indexes — a galaxy's id is its top hub's, its name that hub's title — from
   `in` (`read-input`) and `titles-of` (ids → {id title}). {:galaxies [{:id
   :name :size :hubs [[id title degree] …10] :kinds {kind n}}] :bridges [[id id
   n] …] :unlinked n :other n :detail {galaxy-id {:hubs [[id title degree {galaxy-id
   n}] …50] :links [[id id n] …]}}} and, for `here` and `view`, :ids (slot → galaxy
   id) :slot (id → slot) :hashes :gal :deg :border (per slot) :packed (topic ids)."
  [in titles-of]
  (let [{gs :galaxies :keys [bridges unlinked other gal deg]} (galaxies in)
        ^objects ids (:ids in)
        id-of (fn [i] (aget ids (int i)))
        titles (titles-of (distinct (mapcat (fn [g] (map (comp id-of first) (:hubs g))) gs)))
        gid (mapv (fn [g] (id-of (ffirst (:hubs g)))) gs)
        hub (fn [[i d]] [(id-of i) (get titles (id-of i)) d])]
    {:galaxies (->> (map (fn [id g] {:id id :name (get titles id) :size (:size g) :kinds (:kinds g)
                                     :hubs (mapv hub (take 10 (:hubs g)))})
                         gid gs)
                    ;; biggest first (sizes as they stand after the small groups merged in)
                    (sort-by (fn [g] [(- (long (:size g))) (:id g)])) vec)
     :bridges (mapv (fn [[a b c]] [(gid a) (gid b) c]) bridges)
     :unlinked unlinked
     :other other
     :detail (zipmap gid (map (fn [g] {:hubs (mapv (fn [[_ _ out :as h]] (conj (hub h) (update-keys out gid))) (:hubs g))
                                       :links (mapv (fn [[i j c]] [(id-of i) (id-of j) c]) (:links g))})
                              gs))
     :ids gid
     :slot (zipmap gid (range))
     :border (mapv :border gs)
     :hashes (:hashes in)
     :gal gal
     :deg deg
     :packed (pack ids)}))

(defn here
  "The galaxy topic `id` is in, of `built` (`build`): a galaxy id, \"other\",
   or nil (unlinked, or no such topic)."
  [{:keys [^longs hashes ^ints gal ids]} id]
  (let [p (Arrays/binarySearch hashes (id-hash id))]
    (when (>= p 0)
      (let [s (aget gal p)]
        (cond (>= s 0) (nth ids s) (== s -2) "other")))))

(defn view
  "Galaxy `id` of `built` whole, for a view of it: {:members [[id title degree]
   …] — the page of `limit` from `from`, by degree, then id — :total n :next
   offset-or-nil :border [{:galaxy id-or-\"other\" :name :total n :links n :topics
   [[id title degree] …20 by degree]} …]} — or nil. Titles by `titles-of`.
   ponytail: the members found and sorted per request (a scan of every topic's
   galaxy, ≈ 10 ms at 1M); kept per galaxy if paging a big one is slow."
  [{:keys [slot ^ints gal ^ints deg border packed ids galaxies]} id from limit titles-of]
  (when-let [s (get slot id)]
    (let [s (long s)
          ms (->> (range (alength gal)) (filter #(== s (aget gal (int %))))
                  (map (fn [i] [(- (aget deg (int i))) (id-at packed i) i]))
                  sort vec)
          from (min (count ms) (max 0 (long from)))
          end (min (count ms) (+ from (long limit)))
          page (subvec ms from end)
          bs (border s)
          titles (titles-of (concat (map second page) (for [[_ _ _ ^ints ts] bs i ts] (id-at packed i))))
          named (into {"other" nil} (map (juxt :id :name)) galaxies)
          row (fn [i] (let [tid (id-at packed i)] [tid (get titles tid) (aget deg (int i))]))]
      {:members (mapv (fn [[d tid]] [tid (get titles tid) (- (long d))]) page)
       :total (count ms)
       :next (when (< end (count ms)) end)
       :border (vec (for [[t c e ^ints ts] bs :let [gid (get ids t "other")]]
                      {:galaxy gid :name (named gid) :total c :links e :topics (mapv row ts)}))})))
