package com.devmind.chat;

import java.util.List;
import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

/** Incremental decoder for the single-string response schema supplied to Ollama. */
final class AnswerDecoder {
  static final Map<String, Object> SCHEMA =
      Map.of(
          "type",
          "object",
          "properties",
          Map.of("answer", Map.of("type", "string")),
          "required",
          List.of("answer"),
          "additionalProperties",
          false);

  private enum State {
    OBJECT,
    KEY,
    COLON,
    OPEN_STRING,
    TEXT,
    ESCAPE,
    HEX,
    CLOSE_OBJECT,
    DONE
  }

  private State state = State.OBJECT;
  private int keyOffset;
  private int hexValue;
  private int hexDigits;
  private char highSurrogate;
  private int received;

  private static ResponseStatusException malformed() {
    return new ResponseStatusException(
        HttpStatus.BAD_GATEWAY, "The model returned an invalid answer format.");
  }

  String append(String fragment) {
    if (fragment.length() > 600_000 - received) throw malformed();
    received += fragment.length();
    var output = new StringBuilder();
    for (int i = 0; i < fragment.length(); i++) {
      char ch = fragment.charAt(i);
      switch (state) {
        case OBJECT -> delimiter(ch, '{', State.KEY);
        case KEY -> {
          if (keyOffset == 0 && whitespace(ch)) continue;
          String key = "\"answer\"";
          if (key.charAt(keyOffset++) != ch) throw malformed();
          if (keyOffset == key.length()) state = State.COLON;
        }
        case COLON -> delimiter(ch, ':', State.OPEN_STRING);
        case OPEN_STRING -> delimiter(ch, '"', State.TEXT);
        case TEXT -> {
          if (ch == '"') {
            if (highSurrogate != 0) throw malformed();
            state = State.CLOSE_OBJECT;
          } else if (ch == '\\') state = State.ESCAPE;
          else {
            if (ch < 0x20) throw malformed();
            character(output, ch);
          }
        }
        case ESCAPE -> {
          if (ch == 'u') {
            hexDigits = hexValue = 0;
            state = State.HEX;
          } else {
            char decoded =
                switch (ch) {
                  case '"', '/', '\\' -> ch;
                  case 'b' -> '\b';
                  case 'f' -> '\f';
                  case 'n' -> '\n';
                  case 'r' -> '\r';
                  case 't' -> '\t';
                  default -> throw malformed();
                };
            character(output, decoded);
            state = State.TEXT;
          }
        }
        case HEX -> {
          int digit = Character.digit(ch, 16);
          if (ch > 127 || digit < 0) throw malformed();
          hexValue = hexValue * 16 + digit;
          if (++hexDigits == 4) {
            character(output, (char) hexValue);
            state = State.TEXT;
          }
        }
        case CLOSE_OBJECT -> delimiter(ch, '}', State.DONE);
        case DONE -> {
          if (!whitespace(ch)) throw malformed();
        }
      }
    }
    return output.toString();
  }

  void finish() {
    if (state != State.DONE) throw malformed();
  }

  private void character(StringBuilder output, char ch) {
    if (highSurrogate != 0) {
      if (!Character.isLowSurrogate(ch)) throw malformed();
      output.append(highSurrogate).append(ch);
      highSurrogate = 0;
    } else if (Character.isHighSurrogate(ch)) highSurrogate = ch;
    else if (Character.isLowSurrogate(ch)) throw malformed();
    else output.append(ch);
  }

  private void delimiter(char ch, char expected, State next) {
    if (ch == expected) state = next;
    else if (!whitespace(ch)) throw malformed();
  }

  private static boolean whitespace(char ch) {
    return ch == ' ' || ch == '\n' || ch == '\r' || ch == '\t';
  }
}
