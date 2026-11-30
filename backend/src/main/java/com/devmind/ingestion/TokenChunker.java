package com.devmind.ingestion;

import java.util.*;
import java.util.regex.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

@Component
class TokenChunker {
  // Approximate subword tokens. Long identifiers cannot bypass the chunk budget.
  private static final Pattern TOKEN = Pattern.compile("[\\p{L}\\p{N}_]{1,4}|[^\\s]");
  private final int size, overlap;

  record Part(String content, Integer page, String heading, int lineStart, int lineEnd) {}

  TokenChunker(@Value("${CHUNK_SIZE:500}") int size, @Value("${CHUNK_OVERLAP:100}") int overlap) {
    if (size < 2 || size > 4096 || overlap < 0 || overlap >= size)
      throw new IllegalArgumentException("Invalid chunk bounds.");
    this.size = size;
    this.overlap = overlap;
  }

  List<Part> split(List<TextExtractor.Section> sections) {
    List<Part> out = new ArrayList<>();
    for (var section : sections) split(section, out);
    if (out.isEmpty()) throw new IllegalArgumentException("No extractable text.");
    return out;
  }

  private record Token(int start, int end, int line, String heading, boolean paragraph) {}

  private void split(TextExtractor.Section section, List<Part> out) {
    var window = new ArrayList<Token>(size);
    String heading = null;
    boolean fenced = false;
    int pos = 0, line = 1;
    String source = section.text();
    int fresh = 0;
    while (pos < source.length()) {
      int end = source.indexOf('\n', pos);
      if (end < 0) end = source.length();
      String value = source.substring(pos, end);
      String stripped = value.strip();
      if (stripped.startsWith("\u0060\u0060\u0060") || stripped.startsWith("~~~")) fenced = !fenced;
      if (!fenced && stripped.matches("#{1,6}\\s+.*"))
        heading = stripped.replaceFirst("^#+\\s+", "");
      Matcher matcher = TOKEN.matcher(value);
      boolean paragraph =
          !fenced
              && (pos == 0
                  || (pos > 1 && source.charAt(pos - 2) == '\n')
                  || stripped.startsWith("#"));
      while (matcher.find()) {
        if (window.size() == size) {
          int cut = size;
          for (int i = size - 1; i > Math.max(overlap, size * 3 / 4); i--) {
            if (window.get(i).paragraph()) {
              cut = i;
              break;
            }
          }
          emit(section, window, cut, out);
          window.subList(0, cut - overlap).clear();
          fresh = window.size() - overlap;
        }
        window.add(new Token(pos + matcher.start(), pos + matcher.end(), line, heading, paragraph));
        paragraph = false;
        fresh++;
      }
      pos = end + 1;
      line++;
    }
    if (fresh > 0) emit(section, window, window.size(), out);
  }

  private static void emit(
      TextExtractor.Section section, List<Token> tokens, int end, List<Part> out) {
    if (out.size() >= 20_000) throw new IllegalArgumentException("Document exceeds chunk limit.");
    Token first = tokens.getFirst(), last = tokens.get(end - 1);
    out.add(
        new Part(
            section.text().substring(first.start(), last.end()),
            section.page(),
            first.heading(),
            first.line(),
            last.line()));
  }
}
