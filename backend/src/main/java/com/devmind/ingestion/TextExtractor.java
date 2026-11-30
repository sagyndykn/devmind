package com.devmind.ingestion;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.text.PDFTextStripper;
import org.springframework.stereotype.Component;

@Component
class TextExtractor {
  record Section(Integer page, String text) {}

  private static final int MAX_TEXT = 8_000_000;

  List<Section> extract(String mime, byte[] bytes) throws IOException {
    if (!mime.equals("application/pdf")) {
      var text = new String(bytes, StandardCharsets.UTF_8);
      if (text.length() > MAX_TEXT) throw new IOException("Extracted text exceeds limit.");
      return List.of(new Section(null, text));
    }
    try (var pdf = Loader.loadPDF(bytes)) {
      if (pdf.isEncrypted() || pdf.getNumberOfPages() > 2000)
        throw new IOException("Unsupported PDF size or encryption.");
      var sections = new ArrayList<Section>();
      // One traversal preserves page boundaries without rescanning the document per page.
      new PDFTextStripper() {
        private int total;
        private int start;
        private final StringWriter buffer = new StringWriter();

        void extractPages() throws IOException {
          writeText(pdf, buffer);
        }

        protected void writeString(String text) throws IOException {
          total += text.length();
          if (total > MAX_TEXT) throw new IOException("Extracted text exceeds limit.");
          super.writeString(text);
        }

        protected void endPage(org.apache.pdfbox.pdmodel.PDPage page) throws IOException {
          super.endPage(page);
          var text = buffer.getBuffer().substring(start);
          start = buffer.getBuffer().length();
          sections.add(new Section(getCurrentPageNo(), text));
        }
      }.extractPages();
      return sections;
    }
  }
}
