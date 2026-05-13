package de.haumacher.finanzen.parser;

import java.awt.geom.Rectangle2D;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.function.Predicate;

import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.text.PDFTextStripper;
import org.apache.pdfbox.text.TextPosition;

/**
 * Alle TextRuns einer Seite. Baustein-Sammlung für die Parser-Pipeline:
 * Anker suchen, Regionen daraus berechnen, Region-Text rekonstruieren.
 *
 * Ein TextRun entspricht einem zusammenhängenden Text-Fragment in PDFBox'
 * Default-Tokenisierung — typischerweise ein Wort oder eine kurze Zellen-
 * inhalt-Sequenz mit konstanter Y-Position.
 */
public final class PageText {

  public record TextRun(String text, float x, float y, float w, float h) {
    public float right() { return x + w; }
    public float bottom() { return y + h; }
  }

  private final List<TextRun> runs;

  private PageText(List<TextRun> runs) {
    this.runs = List.copyOf(runs);
  }

  public List<TextRun> runs() { return runs; }

  /** Liest alle TextRuns einer Seite. */
  public static PageText of(PDDocument doc, int pageIndex) throws IOException {
    var collector = new RunCollector();
    collector.setSortByPosition(true);
    collector.setStartPage(pageIndex + 1);
    collector.setEndPage(pageIndex + 1);
    collector.getText(doc);
    return new PageText(collector.runs);
  }

  // --- Anker-Suche ---------------------------------------------------------

  public Optional<TextRun> findFirst(Predicate<String> pred) {
    return runs.stream().filter(r -> pred.test(r.text())).findFirst();
  }

  public Optional<TextRun> findFirstAfter(float minY, Predicate<String> pred) {
    return runs.stream()
        .filter(r -> r.y() > minY && pred.test(r.text()))
        .findFirst();
  }

  /** Findet den ersten TextRun mit exaktem Text — wirft, wenn keiner. */
  public TextRun anchor(String exact) {
    return findFirst(exact::equals)
        .orElseThrow(() -> new IllegalStateException("Anker nicht gefunden: " + exact));
  }

  public TextRun anchorAfter(float minY, Predicate<String> pred) {
    return findFirstAfter(minY, pred)
        .orElseThrow(() -> new IllegalStateException("Anker nach y=" + minY + " nicht gefunden"));
  }

  // --- Region-Text rekonstruieren -----------------------------------------

  /**
   * Liefert den Text einer rechteckigen Region: TextRuns sortiert nach (y, x);
   * gleiche Y-Linie (Toleranz: halbe Glyph-Höhe) wird per Space verbunden,
   * Zeilenwechsel per Newline.
   */
  public String textInRegion(Rectangle2D area) {
    var inRegion = runs.stream()
        .filter(r -> area.contains(r.x() + r.w() / 2, r.y() + r.h() / 2))
        .sorted(Comparator.<TextRun>comparingDouble(TextRun::y)
            .thenComparingDouble(TextRun::x))
        .toList();

    var sb = new StringBuilder();
    TextRun prev = null;
    for (TextRun r : inRegion) {
      if (prev != null) {
        boolean sameLine = Math.abs(r.y() - prev.y()) < Math.max(prev.h(), r.h()) / 2;
        sb.append(sameLine ? ' ' : '\n');
      }
      sb.append(r.text());
      prev = r;
    }
    return sb.toString();
  }

  // --- Sammler-Implementierung --------------------------------------------

  private static class RunCollector extends PDFTextStripper {
    final List<TextRun> runs = new ArrayList<>();

    RunCollector() throws IOException {}

    @Override
    protected void writeString(String text, List<TextPosition> positions) {
      if (positions.isEmpty()) return;
      TextPosition first = positions.get(0);
      TextPosition last = positions.get(positions.size() - 1);
      float x = first.getXDirAdj();
      float y = first.getYDirAdj();
      float w = (last.getXDirAdj() + last.getWidthDirAdj()) - x;
      float h = first.getHeightDir();
      runs.add(new TextRun(text, x, y, w, h));
    }
  }
}
