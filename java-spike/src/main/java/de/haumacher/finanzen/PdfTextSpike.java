package de.haumacher.finanzen;

import java.io.IOException;
import java.nio.file.Paths;
import java.util.List;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.text.PDFTextStripper;
import org.apache.pdfbox.text.TextPosition;

/**
 * Vergleich verschiedener Text-Extraktions-Strategien mit Apache PDFBox.
 * PDFs speichern keine Spaces, sondern Glyphen-Positionen. Spaces werden beim
 * Lesen aus Glyphen-Abständen rekonstruiert — bei dicht gesetzten Footern
 * verschwinden sie.
 */
public class PdfTextSpike {

  public static void main(String[] args) throws IOException {
    if (args.length < 1) {
      System.err.println("usage: PdfTextSpike <pdf>");
      System.exit(2);
    }
    var file = Paths.get(args[0]).toFile();

    print("Strategy 1 — Default PDFTextStripper", () -> {
      var s = new PDFTextStripper();
      s.setSortByPosition(true);
      return s;
    }, file);

    print("Strategy 2 — Tuned tolerances (more aggressive spaces)", () -> {
      var s = new PDFTextStripper();
      s.setSortByPosition(true);
      // Default 0.5 (relativ zur Font-Space-Breite); niedriger = mehr Spaces.
      s.setSpacingTolerance(0.3f);
      // Glyph-Breiten-Mittelung; niedriger = empfindlicher.
      s.setAverageCharTolerance(0.3f);
      return s;
    }, file);

    print("Strategy 3 — Gap-based detection (custom writeString)", () -> {
      var s = new GapBasedStripper();
      s.setSortByPosition(true);
      return s;
    }, file);
  }

  @FunctionalInterface
  private interface StripperFactory {
    PDFTextStripper create() throws IOException;
  }

  private static void print(String label, StripperFactory f, java.io.File pdf) throws IOException {
    System.out.println("=== " + label + " ===");
    try (PDDocument doc = Loader.loadPDF(pdf)) {
      System.out.println(f.create().getText(doc));
    }
  }

  /**
   * Fügt zwischen Glyphen einen Space ein, wenn der Abstand größer ist als
   * {@code GAP_FACTOR × Höhe} der vorhergehenden Glyphe. Anders als die
   * PDFBox-Default-Heuristik vergleicht das nicht mit der Font-Space-Breite
   * (die im PDF oft falsch deklariert ist), sondern mit der tatsächlichen
   * Glyph-Geometrie.
   */
  static class GapBasedStripper extends PDFTextStripper {
    private static final float GAP_FACTOR = 0.25f;

    @Override
    protected void writeString(String text, List<TextPosition> positions) throws IOException {
      var sb = new StringBuilder();
      TextPosition prev = null;
      for (TextPosition tp : positions) {
        if (prev != null) {
          float gap = tp.getXDirAdj() - (prev.getXDirAdj() + prev.getWidthDirAdj());
          float ref = prev.getHeightDir() > 0 ? prev.getHeightDir() : prev.getWidthDirAdj();
          if (gap > ref * GAP_FACTOR) {
            sb.append(' ');
          }
        }
        sb.append(tp.getUnicode());
        prev = tp;
      }
      writeString(sb.toString());
    }
  }
}
