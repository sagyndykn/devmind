package com.devmind.github;

import java.net.URI;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

final class ImportPolicy {
  private static final Set<String> EXTENSIONS =
      Set.of(
          "java", "py", "js", "jsx", "ts", "tsx", "sql", "yaml", "yml", "json", "xml", "md", "txt");
  private static final Set<String> OMIT =
      Set.of(
          "node_modules",
          "vendor",
          "build",
          "target",
          "out",
          "dist",
          "coverage",
          "generated",
          "__pycache__",
          "venv",
          "bin",
          "obj");
  private static final Pattern SECRET =
      Pattern.compile(
          "(?im)-----BEGIN [A-Z ]*PRIVATE"
              + " KEY-----|\\b(?:gh[pousr]_[a-z0-9]{20,}|github_pat_[a-z0-9_]{20,}|AKIA[A-Z0-9]{16})\\b"
              + "|(?:password|passwd|api[_-]?key|access[_-]?token|client[_-]?secret)\\s*[\"']?\\s*[:=]\\s*[\"']?[^\\s\"'$<{]{6,}");

  private ImportPolicy() {}

  static String slug(String url) {
    URI uri;
    try {
      uri = URI.create(url);
    } catch (RuntimeException ex) {
      throw new IllegalArgumentException("Enter a public GitHub repository URL.");
    }
    if (!"https".equals(uri.getScheme())
        || !"github.com".equalsIgnoreCase(uri.getRawAuthority())
        || uri.getRawQuery() != null
        || uri.getRawFragment() != null
        || !uri.getRawPath().matches("/[A-Za-z0-9][A-Za-z0-9-]{0,38}/[A-Za-z0-9_.-]{1,100}/?")) {
      throw new IllegalArgumentException("Use https://github.com/owner/repository.");
    }
    String slug = uri.getPath().substring(1).replaceFirst("/$", "").replaceFirst("\\.git$", "");
    if (slug.endsWith("/") || slug.endsWith("/.") || slug.endsWith("/.."))
      throw new IllegalArgumentException("Invalid repository name.");
    return slug;
  }

  static String branch(String branch) {
    if (branch == null
        || branch.length() > 180
        || !branch.matches("[a-zA-Z0-9_-][a-zA-Z0-9_./-]*")
        || branch.contains("..")
        || branch.contains("//")
        || branch.endsWith("/")
        || branch.endsWith(".lock")) {
      throw new IllegalArgumentException("Invalid branch name.");
    }
    return branch;
  }

  static boolean accepts(String path) {
    if (path == null || path.length() > 500 || !path.matches("[\\p{L}\\p{N} _./@+-]+"))
      return false;
    String[] parts = path.toLowerCase(Locale.ROOT).split("/", -1);
    for (String part : parts) {
      if (part.isBlank() || part.startsWith(".") || OMIT.contains(part)) return false;
    }
    String name = parts[parts.length - 1];
    int dot = name.lastIndexOf('.');
    return dot > 0
        && EXTENSIONS.contains(name.substring(dot + 1))
        && !name.matches(
            ".*(?:secret|credential|passwd|password|private[_-]?key|\\.min\\.|\\.generated\\.|package-lock|yarn\\.lock|pnpm-lock).*");
  }

  static boolean safeContent(byte[] bytes) {
    try {
      String text = StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes)).toString();
      return !text.isBlank()
          && text.chars().noneMatch(c -> c < 32 && c != 9 && c != 10 && c != 13)
          && !SECRET.matcher(text).find();
    } catch (CharacterCodingException ex) {
      return false;
    }
  }
}
