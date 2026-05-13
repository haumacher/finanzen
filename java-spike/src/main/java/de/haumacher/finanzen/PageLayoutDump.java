package de.haumacher.finanzen;

import java.io.IOException;
import java.nio.file.Paths;
import java.util.List;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.text.PDFTextStripper;
import org.apache.pdfbox.text.TextPosition;

/**
 * Dumps the (x, y, width, text) of each extracted line to figure out where
 * the logical regions (Briefkopf, Wertpapierabrechnungs-Block, Footer) sit
 * on the page. Used once to pick coordinates for PDFTextStripperByArea.
 */
public class PageLayoutDump extends PDFTextStripper {

  public static void main(String[] args) throws IOException {
    if (args.length < 1) {
      System.err.println("usage: PageLayoutDump <pdf>");
      System.exit(2);
    }
    try (PDDocument doc = Loader.loadPDF(Paths.get(args[0]).toFile())) {
      PDPage page = doc.getPage(0);
      System.out.printf("Page mediabox: %s%n", page.getMediaBox());
      var dump = new PageLayoutDump();
      dump.setSortByPosition(true);
      dump.getText(doc);
    }
  }

  @Override
  protected void writeString(String text, List<TextPosition> positions) throws IOException {
    if (positions.isEmpty()) return;
    TextPosition first = positions.get(0);
    TextPosition last = positions.get(positions.size() - 1);
    float x = first.getXDirAdj();
    float y = first.getYDirAdj();
    float width = (last.getXDirAdj() + last.getWidthDirAdj()) - x;
    System.out.printf("x=%6.1f y=%6.1f w=%6.1f  | %s%n", x, y, width, text);
  }
}
