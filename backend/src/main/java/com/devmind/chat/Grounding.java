package com.devmind.chat;

import com.devmind.retrieval.RetrievalService.Source;
import java.util.*;
import java.util.regex.Pattern;

final class Grounding {
  static final String INSUFFICIENT =
      "I could not find enough information in the selected knowledge base to answer this question.";
  private static final Pattern CITATION = Pattern.compile("\\[(\\d+)\\]");

  static List<Source> bound(List<Source> sources, int budget) {
    var selected = new ArrayList<Source>();
    for (var source : sources) {
      int remaining = budget - 32;
      if (remaining < 64) break;
      var text = source.content().substring(0, Math.min(source.content().length(), remaining));
      selected.add(source.withContent(text));
      budget -= text.length() + 32;
    }
    return List.copyOf(selected);
  }

  static String validate(String answer, int sourceCount) {
    if (answer == null) return INSUFFICIENT;
    String text = answer.strip();
    var matches = CITATION.matcher(text);
    boolean hasSource = false;
    while (matches.find()) {
      String id = matches.group(1);
      if (id.length() > 3 || id.startsWith("0") || Integer.parseInt(id) > sourceCount)
        return INSUFFICIENT;
      hasSource = true;
    }
    return hasSource ? text : INSUFFICIENT;
  }

  // Keep partial tags between model events so reasoning is never sent to the browser.
  static final class VisibleText {
    private final StringBuilder pending = new StringBuilder();
    private boolean reasoning;

    String append(String value, boolean end) {
      pending.append(value);
      var visible = new StringBuilder();
      while (!pending.isEmpty()) {
        String tag = reasoning ? "</think>" : "<think>";
        int index = pending.indexOf(tag);
        if (index >= 0) {
          if (!reasoning) visible.append(pending, 0, index);
          pending.delete(0, index + tag.length());
          reasoning = !reasoning;
        } else {
          int retained = 0;
          if (!end) {
            for (int i = Math.min(pending.length(), tag.length() - 1); i > 0; i--) {
              if (tag.startsWith(pending.substring(pending.length() - i))) {
                retained = i;
                break;
              }
            }
          }
          if (!reasoning) visible.append(pending, 0, pending.length() - retained);
          pending.delete(0, pending.length() - retained);
          break;
        }
      }
      return visible.toString();
    }
  }
}
