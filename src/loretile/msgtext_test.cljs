(ns loretile.msgtext-test
  "A message's formatting (loretile.msgtext): every mark, links only http(s),
   mentions, and text that never becomes HTML."
  (:require [clojure.test :refer [deftest is testing]]
            [loretile.msgtext :as mt]))

(deftest marks-links-and-mentions
  (testing "inline marks"
    (is (= ["a " [:strong "b"] " " [:strong "c"] " " [:em "d"] " " [:s "e"] " " [:code "f *g*"]]
           (mt/parse "a *b* **c** _d_ ~e~ `f *g*`")))
    (is (= [[:strong "x " [:em "y"]]] (mt/parse "**x _y_**")) "nested")
    (is (= ["snake_case_name and 2 * 3 * 4"] (mt/parse "snake_case_name and 2 * 3 * 4")) "no mark inside a word or around spaces"))
  (testing "a code block keeps its text whole"
    (is (= ["see " [:pre [:code "x = *1*\ny"]] " done"] (mt/parse "see ```\nx = *1*\ny\n``` done")))
    (is (= ["open ```code"] (mt/parse "open ```code")) "an unclosed block is text"))
  (testing "links: http(s) only, a closing punctuation left out"
    (is (= ["go " [:a {:href "https://ex.com/a?b=1" :target "_blank" :rel "noopener noreferrer"} "https://ex.com/a?b=1"] "."]
           (mt/parse "go https://ex.com/a?b=1.")))
    (is (= ["javascript:alert(1)"] (mt/parse "javascript:alert(1)"))))
  (testing "line breaks"
    (is (= ["a" [:br] "b"] (mt/parse "a\nb"))))
  (testing "mentions: the longest name first, the reader's own marked"
    (is (= ["hi " [:span.conv-at {:class nil} "@Ann Lee"] " and " [:span.conv-at {:class "me"} "@Bo"]]
           (mt/parse "hi @Ann Lee and @Bo" {:names ["Ann" "Ann Lee" "Bo"] :me "Bo"}))))
  (testing "text is text: no HTML ever"
    (is (= ["<script>alert(1)</script>"] (mt/parse "<script>alert(1)</script>")))))

(defn- bare
  "Hiccup without its attribute maps (the blocks carry their look inline)."
  [x]
  (cond (vector? x) (vec (map bare (remove map? x)))
        (seq? x) (map bare x)
        :else x))

(deftest an-answers-blocks
  (testing "headings, lists and tables only with :blocks (an assistant's answer, issues #8 #21)"
    (is (= ["# Plan"] (mt/parse "# Plan")) "a conversation message keeps its text")
    (is (= [[:div.md-h "Plan " [:strong "now"]]] (bare (mt/parse "## Plan **now**" {:blocks true}))))
    (is (= ["Open:" [:ul [:li [:strong "a"]] [:li "b"]] [:ol [:li "one"] [:li "two"]] "done"]
           (bare (mt/parse "Open:\n- **a**\n* b\n\n1. one\n2) two\n\ndone" {:blocks true})))))
  (testing "a table: header, rule, rows — cells inline, nothing else"
    (is (= [[:div.md-table [:table [:thead [:tr [:th "Plan"] [:th "Who"]]]
                            [:tbody [:tr [:td [:strong "ap-1"]] [:td "Lena"]] [:tr [:td "ap-2"] [:td]]]]]
            "after"]
           (bare (mt/parse "| Plan | Who |\n|---|:---:|\n| **ap-1** | Lena |\n| ap-2 | |\nafter" {:blocks true}))))
    (is (= "auto" (get-in (first (mt/parse "| a |\n|---|\n| 1 |" {:blocks true})) [1 :style :overflow-x])) "a wide table scrolls sideways in a narrow panel")
    (is (= ["| a | b |" [:br] "no rule"] (bare (mt/parse "| a | b |\nno rule" {:blocks true}))) "no rule row: text"))
  (testing "still text, never HTML"
    (is (= [[:ul [:li "<b>x</b>"]]] (bare (mt/parse "- <b>x</b>" {:blocks true}))))))
