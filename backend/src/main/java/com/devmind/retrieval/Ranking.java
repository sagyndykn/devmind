package com.devmind.retrieval;

import com.devmind.embedding.VectorIndex.Match;
import java.util.*;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

final class Ranking {
  private Ranking() {}

  private static final Pattern TOKENS = Pattern.compile("[\\p{L}\\p{N}_]+");

  static List<Match> fuse(List<Match> dense, List<Match> lexical) {
    var scores = new HashMap<UUID, Double>();
    for (var list : List.of(dense, lexical)) {
      for (int i = 0; i < list.size(); i++)
        scores.merge(list.get(i).id(), 1.0 / (61 + i), Double::sum);
    }
    return scores.entrySet().stream()
        .map(e -> new Match(e.getKey(), e.getValue()))
        .sorted(Comparator.comparingDouble(Match::score).reversed().thenComparing(Match::id))
        .toList();
  }

  static Set<String> terms(String text) {
    return TOKENS
        .matcher(text.toLowerCase(Locale.ROOT))
        .results()
        .map(r -> r.group())
        .collect(Collectors.toSet());
  }

  static double rerank(double normalizedScore, Set<String> query, String content) {
    var terms = terms(content);
    double coverage =
        query.stream().filter(terms::contains).count() / (double) Math.max(1, query.size());
    return .8 * normalizedScore + .2 * coverage;
  }
}
