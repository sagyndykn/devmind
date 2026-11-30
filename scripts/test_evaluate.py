import unittest
from evaluate import check_answer, percentile, relevance


class EvaluationTests(unittest.TestCase):
    def test_ranks_count_distinct_relevant_documents(self):
        scores = relevance([{"documentId": n} for n in ("c","b","b","a")], {"a","b"})
        self.assertEqual([scores[k] for k in ("recallAt1","recallAt3","recallAt5","precisionAt5","mrr")],
                         [0, .5, 1, .4, .5])

    def test_fabricated_citations_fail_even_if_other_citations_are_valid(self):
        source = {"content": "three pulses", "documentId": "a"}
        reply = {"answer": "Three pulses [1] [3]", "sources": [source]}
        self.assertFalse(check_answer(reply, {"a"}, "three pulses")["citationValid"])
        reply["answer"] = "Three pulses [1]"
        self.assertTrue(check_answer(reply, {"a"}, "three pulses")["citedExpectedEvidence"])

    def test_nearest_rank_percentiles(self):
        self.assertEqual(percentile([4, 2, 1, 3], .5), 2)
        self.assertEqual(percentile([4, 2, 1, 3], .95), 4)
        self.assertIsNone(percentile([], .95))

if __name__ == "__main__":
    unittest.main()
