package de.haumacher.finanzen.parser;

import java.awt.geom.Rectangle2D;

import de.haumacher.finanzen.parser.PageText.TextRun;

/**
 * Fluent-Builder für rechteckige Regionen, definiert relativ zu Ankern.
 * Jede Methode setzt eine der vier Kanten (left/right/top/bottom). Pad-Werte
 * geben Zusatzabstand in Punkten — positiv = nach außen.
 *
 * Beispiel:
 * <pre>
 *   Region.builder()
 *       .left(0)
 *       .right(pageWidth)
 *       .topOf(wpa, 5f)
 *       .bottomOf(valuta, 2f)
 *       .build();
 * </pre>
 */
public final class Region {

  private Float left, right, top, bottom;

  private Region() {}

  public static Region builder() {
    return new Region();
  }

  public Region left(float x) { this.left = x; return this; }
  public Region right(float x) { this.right = x; return this; }
  public Region top(float y) { this.top = y; return this; }
  public Region bottom(float y) { this.bottom = y; return this; }

  /** Region linke Kante = anchor.x - padding. */
  public Region leftOf(TextRun a, float padding) { this.left = a.x() - padding; return this; }
  /** Region rechte Kante = anchor.right + padding. */
  public Region rightOf(TextRun a, float padding) { this.right = a.right() + padding; return this; }
  /** Region obere Kante = anchor.y - padding. */
  public Region topOf(TextRun a, float padding) { this.top = a.y() - padding; return this; }
  /** Region untere Kante = anchor.bottom + padding. */
  public Region bottomOf(TextRun a, float padding) { this.bottom = a.bottom() + padding; return this; }

  public Rectangle2D build() {
    if (left == null || right == null || top == null || bottom == null) {
      throw new IllegalStateException("Region nicht vollständig: left=" + left
          + " right=" + right + " top=" + top + " bottom=" + bottom);
    }
    return new Rectangle2D.Float(left, top, right - left, bottom - top);
  }
}
