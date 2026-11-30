package com.devmind.document;

import static com.devmind.common.ApiErrors.invalid;

import java.nio.ByteBuffer;
import java.nio.charset.*;
import java.util.*;
import org.apache.tika.Tika;

final class FileValidation {
  static final int MAX_BYTES = 20 * 1024 * 1024;
  private static final Tika TIKA = new Tika();

  static String uploadName(String name) {
    if (name == null
        || name.isBlank()
        || name.length() > 255
        || name.matches("(?s).*[\\\\/:\\p{Cntrl}].*")) throw invalid("Supply a plain filename.");
    return name.strip();
  }

  static String validate(String name, byte[] bytes, boolean repository) {
    if (bytes.length == 0 || bytes.length > MAX_BYTES)
      throw invalid("Files must contain between 1 byte and 20 MiB.");
    String ext = name.substring(name.lastIndexOf('.') + 1).toLowerCase(Locale.ROOT);
    if (ext.equals("pdf") && !repository) {
      if (!"application/pdf".equals(TIKA.detect(bytes))) throw invalid("Invalid PDF signature.");
      return "application/pdf";
    }
    if (!repository && !Set.of("md", "markdown", "txt").contains(ext))
      throw invalid("Choose a PDF, Markdown or text file.");
    try {
      var chars = StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes));
      if (chars.chars().anyMatch(c -> c < 32 && !Character.isWhitespace(c)))
        throw invalid("Binary files are unsupported.");
      if (chars.toString().isBlank()) throw invalid("File contains no text.");
    } catch (CharacterCodingException ex) {
      throw invalid("Expected UTF-8 text.");
    }
    return ext.equals("md") || ext.equals("markdown") ? "text/markdown" : "text/plain";
  }
}
