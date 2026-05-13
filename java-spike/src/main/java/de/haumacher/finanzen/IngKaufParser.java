package de.haumacher.finanzen;

import java.awt.geom.Rectangle2D;
import java.io.IOException;
import java.math.BigDecimal;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;

import de.haumacher.finanzen.parser.PageText;
import de.haumacher.finanzen.parser.PageText.TextRun;
import de.haumacher.finanzen.parser.Region;

/**
 * Parser für ING-DiBa "Wertpapierabrechnung"-PDFs in Java.
 *
 * Strategie: Statt eines globalen Text-Strippers werden vier feste
 * Rechteck-Areas auf der Seite extrahiert (Briefadresse, Depot-Header,
 * Hauptblock, Frei-Text). Dadurch verschmelzen Spalten gleicher Y-Höhe
 * nicht mehr — Problem aus PdfTextSpike Strategy 1 vermieden.
 *
 * Koordinaten in PDF-Punkten (1pt = 1/72 inch). A4 = 595 × 842 pt.
 * Areas wurden anhand der Glyph-Positionen aus PageLayoutDump kalibriert.
 */
public class IngKaufParser {

  // y_top, x_left, breite, höhe — alle in Punkten.
  // Nur diese Felder dürfen mehrzeilig sein. Ohne Whitelist würde z.B. eine
  // Frei-Text-Note, die in die main-Area rutscht, an das letzte Feld
  // (typisch: Valuta) angehängt.
  private static final Set<String> MULTILINE_FIELDS = Set.of("Wertpapierbezeichnung");

  // Bekannte Labels im Hauptblock. Längere zuerst, damit "Kurswert" nicht
  // mit "Kurs" matcht.
  private static final List<String> LABELS = List.of(
      "Endbetrag zu Ihren Lasten",
      "Endbetrag zu Ihren Gunsten",
      "Ausführungstag / -zeit",
      "Wertpapierbezeichnung",
      "Abrechnungs-IBAN",
      "Ausführungstag",
      "Zwischensumme",
      "Handelsplatz",
      "Ordernummer",
      "ISIN (WKN)",
      "Kurswert",
      "Provision",
      "Courtage",
      "Nominale",
      "Rabatt",
      "Valuta",
      "Kurs"
  );

  private static final Set<String> ADJUSTMENT_LABELS = Set.of("Rabatt", "Provision", "Courtage");

  private static final DateTimeFormatter DATE_FMT = DateTimeFormatter.ofPattern("dd.MM.yyyy");
  private static final Pattern NUMBER = Pattern.compile("[+\\-]?\\s*\\d{1,3}(?:\\.\\d{3})*(?:,\\d+)?");
  private static final Pattern DATE = Pattern.compile("\\d{2}\\.\\d{2}\\.\\d{4}");

  public record Adjustment(String label, BigDecimal amount) {}

  public record Settlement(
      LocalDate documentDate,
      String orderType,
      String orderNumber,
      String isin,
      String wkn,
      String securityName,
      BigDecimal quantity,
      String quantityUnit,
      BigDecimal price,
      String priceCurrency,
      String tradingVenue,
      LocalDate executionDate,
      BigDecimal grossValue,
      BigDecimal netTotal,
      String netDirection,
      String settlementIban,
      LocalDate valueDate,
      String depotId,
      List<String> depotHolders,
      List<Adjustment> adjustments,
      List<String> notes
  ) {}

  public Settlement parse(Path pdfPath) throws IOException {
    try (PDDocument doc = Loader.loadPDF(pdfPath.toFile())) {
      PDPage page = doc.getPage(0);
      float pageWidth = page.getMediaBox().getWidth();

      PageText pageText = PageText.of(doc, 0);
      Map<String, Rectangle2D> areas = computeAreas(pageText, pageWidth);

      Map<String, String> regions = new LinkedHashMap<>();
      for (var e : areas.entrySet()) {
        regions.put(e.getKey(), pageText.textInRegion(e.getValue()));
      }
      return parseRegions(regions);
    }
  }

  /**
   * Regionen werden über Anker-Texte definiert, nicht über feste Pixel-
   * Koordinaten. Das macht den Parser tolerant gegen vertikale wie
   * horizontale Layout-Drift zwischen Dokumentvarianten.
   */
  private Map<String, Rectangle2D> computeAreas(PageText pageText, float pageWidth) {
    TextRun wpa = pageText.anchor("Wertpapierabrechnung");
    TextRun depotinhaber = pageText.anchor("Depotinhaber:");
    TextRun valuta = pageText.anchorAfter(wpa.y(), "Valuta"::equals);

    // Erste Frei-Text-Note nach Valuta (typisch: "Wertpapiere zugunsten ...").
    TextRun firstNote = pageText.anchorAfter(valuta.y(),
        t -> t.startsWith("Wertpapiere zugunsten"));

    // Ende des Notes-Blocks: Anfang des ING-"Bei Fragen..."-Footers.
    TextRun beiFragen = pageText.anchorAfter(firstNote.y(), "Bei"::equals);

    Rectangle2D depot = Region.builder()
        .leftOf(depotinhaber, 5f)
        .right(pageWidth)
        .topOf(depotinhaber, 5f)
        .bottom(wpa.y() - 10f)
        .build();

    Rectangle2D main = Region.builder()
        .left(0f)
        .right(pageWidth)
        .topOf(wpa, 5f)
        .bottomOf(valuta, 2f)
        .build();

    Rectangle2D notes = Region.builder()
        .left(0f)
        .right(pageWidth)
        .topOf(firstNote, 2f)
        .bottom(beiFragen.y() - 5f)
        .build();

    return Map.of("depot", depot, "main", main, "notes", notes);
  }

  // --- Region-Parser --------------------------------------------------------

  private Settlement parseRegions(Map<String, String> regions) {
    DepotHeader hdr = parseDepotHeader(regions.get("depot"));
    MainBlock main = parseMainBlock(regions.get("main"));
    List<String> notes = parseNotes(regions.get("notes"));

    BigDecimal netTotal;
    String netDirection;
    if (main.fields.containsKey("Endbetrag zu Ihren Lasten")) {
      netTotal = parseMoney(main.fields.get("Endbetrag zu Ihren Lasten")).amount;
      netDirection = "Lasten";
    } else if (main.fields.containsKey("Endbetrag zu Ihren Gunsten")) {
      netTotal = parseMoney(main.fields.get("Endbetrag zu Ihren Gunsten")).amount;
      netDirection = "Gunsten";
    } else {
      throw new IllegalStateException("Kein Endbetrag gefunden");
    }

    List<Adjustment> adjustments = new ArrayList<>();
    for (String lab : ADJUSTMENT_LABELS) {
      if (main.fields.containsKey(lab)) {
        adjustments.add(new Adjustment(lab, parseMoney(main.fields.get(lab)).amount));
      }
    }

    var quantity = parseQuantity(main.fields.get("Nominale"));
    var price = parseMoney(main.fields.get("Kurs"));
    var gross = parseMoney(main.fields.get("Kurswert"));

    var isinWkn = parseIsinWkn(main.fields.get("ISIN (WKN)"));

    String execField = main.fields.getOrDefault(
        "Ausführungstag / -zeit", main.fields.get("Ausführungstag"));
    LocalDate executionDate = LocalDate.parse(findDate(execField), DATE_FMT);

    Settlement s = new Settlement(
        hdr.documentDate,
        main.orderType,
        main.fields.get("Ordernummer"),
        isinWkn[0],
        isinWkn[1],
        main.securityName,
        quantity.amount,
        quantity.unit,
        price.amount,
        price.currency,
        main.fields.get("Handelsplatz"),
        executionDate,
        gross.amount,
        netTotal,
        netDirection,
        main.fields.get("Abrechnungs-IBAN"),
        LocalDate.parse(main.fields.get("Valuta"), DATE_FMT),
        hdr.depotId,
        hdr.depotHolders,
        adjustments,
        notes
    );
    validate(s);
    return s;
  }

  // --- Depot-Header --------------------------------------------------------

  private record DepotHeader(List<String> depotHolders, String depotId, LocalDate documentDate) {}

  private DepotHeader parseDepotHeader(String text) {
    // Format der Area (von oben):
    //   Depotinhaber: Bernhard Haumacher
    //   Sandra Haumacher
    //   Direkt-Depot Nr.: 8000891440
    //   Datum: 16.04.2026
    //   Seite: 1 von 1
    List<String> lines = Arrays.stream(text.split("\\r?\\n"))
        .map(String::strip).filter(s -> !s.isEmpty()).toList();

    List<String> holders = new ArrayList<>();
    String depotId = "";
    LocalDate documentDate = null;

    for (int i = 0; i < lines.size(); i++) {
      String ln = lines.get(i);
      if (ln.startsWith("Depotinhaber:")) {
        holders.add(ln.substring("Depotinhaber:".length()).strip());
        // Folgezeilen bis zum nächsten bekannten Label.
        int j = i + 1;
        while (j < lines.size() && !startsWithLabel(lines.get(j))) {
          holders.add(lines.get(j).strip());
          j++;
        }
      } else if (ln.startsWith("Direkt-Depot Nr.:")) {
        depotId = ln.substring("Direkt-Depot Nr.:".length()).strip();
      } else if (ln.startsWith("Datum:")) {
        documentDate = LocalDate.parse(
            ln.substring("Datum:".length()).strip(), DATE_FMT);
      }
    }
    return new DepotHeader(holders, depotId, documentDate);
  }

  private static boolean startsWithLabel(String ln) {
    return ln.startsWith("Direkt-Depot Nr.:")
        || ln.startsWith("Datum:")
        || ln.startsWith("Seite:");
  }

  // --- Hauptblock ----------------------------------------------------------

  private record MainBlock(String orderType, String securityName, Map<String, String> fields) {}

  /**
   * Im Hauptblock stehen die Felder zweispaltig: Label links (x≈67),
   * Wert(e) rechts (x≈237 / x≈360). PDFTextStripperByArea liefert sie
   * pro Zeile bereits sortiert (Y, X). Wir splitten anhand der Labels:
   * Zeilenanfang = Label, Rest = Wert. Wenn Folgezeile mit keinem Label
   * beginnt, ist es Fortsetzung (z.B. mehrzeilige Wertpapierbezeichnung).
   */
  private MainBlock parseMainBlock(String text) {
    List<String> lines = Arrays.stream(text.split("\\r?\\n"))
        .map(String::strip).filter(s -> !s.isEmpty()).toList();

    String orderType = "";
    Map<String, String> fields = new LinkedHashMap<>();
    String currentLabel = null;

    for (String ln : lines) {
      if (ln.startsWith("Wertpapierabrechnung")) {
        orderType = ln.substring("Wertpapierabrechnung".length()).strip();
        currentLabel = null;
        continue;
      }
      String label = matchLabel(ln);
      if (label != null) {
        String value = ln.substring(label.length()).strip();
        fields.put(label, value);
        currentLabel = label;
      } else if (currentLabel != null && MULTILINE_FIELDS.contains(currentLabel)) {
        fields.merge(currentLabel, ln, (a, b) -> a + " " + b);
      }
    }

    // "Wertpapierbezeichnung" sammelt potenziell mehrzeilig — als eigenes Feld behalten.
    String securityName = fields.getOrDefault("Wertpapierbezeichnung", "").trim();

    return new MainBlock(orderType, securityName, fields);
  }

  private static String matchLabel(String line) {
    return LABELS.stream()
        .sorted(Comparator.comparingInt(String::length).reversed())
        .filter(line::startsWith)
        .findFirst()
        .orElse(null);
  }

  // --- Notizen -------------------------------------------------------------

  private List<String> parseNotes(String text) {
    return Arrays.stream(text.split("\\r?\\n"))
        .map(String::strip)
        .filter(s -> !s.isEmpty())
        .toList();
  }

  // --- Wert-Parser ---------------------------------------------------------

  private record Money(BigDecimal amount, String currency) {}
  private record Quantity(BigDecimal amount, String unit) {}

  private Money parseMoney(String raw) {
    // "EUR 87,67325" / "EUR - 7,87" / "EUR 1.267,10"
    Matcher m = Pattern.compile("^([A-Z]{3})\\s+([+\\-]?\\s*[\\d.,]+)$").matcher(raw.strip());
    if (!m.matches()) throw new IllegalArgumentException("Money expected: " + raw);
    return new Money(parseDecimal(m.group(2)), m.group(1));
  }

  private Quantity parseQuantity(String raw) {
    // "Stück 1,80072"
    Matcher m = Pattern.compile("^(\\S+)\\s+([\\d.,]+)$").matcher(raw.strip());
    if (!m.matches()) throw new IllegalArgumentException("Quantity expected: " + raw);
    return new Quantity(parseDecimal(m.group(2)), m.group(1));
  }

  private String[] parseIsinWkn(String raw) {
    // "LU0099574567 (921800)"
    Matcher m = Pattern.compile("^(\\S+)\\s+\\((\\S+)\\)$").matcher(raw.strip());
    if (!m.matches()) throw new IllegalArgumentException("ISIN (WKN) expected: " + raw);
    return new String[] { m.group(1), m.group(2) };
  }

  private static BigDecimal parseDecimal(String s) {
    // "1.267,10" -> "1267.10"; "- 7,87" -> "-7.87"
    String cleaned = s.replace(" ", "").replace(".", "").replace(",", ".");
    return new BigDecimal(cleaned);
  }

  private static String findDate(String s) {
    Matcher m = DATE.matcher(s);
    if (!m.find()) throw new IllegalArgumentException("Date expected: " + s);
    return m.group();
  }

  // --- Plausibilitäts-Checks -----------------------------------------------

  private void validate(Settlement s) {
    List<String> problems = new ArrayList<>();

    BigDecimal computedGross = s.quantity.multiply(s.price)
        .setScale(2, java.math.RoundingMode.HALF_UP);
    if (computedGross.subtract(s.grossValue).abs().compareTo(new BigDecimal("0.01")) > 0) {
      problems.add("quantity*price=" + computedGross + " != grossValue=" + s.grossValue);
    }

    BigDecimal adjSum = s.adjustments.stream()
        .map(Adjustment::amount)
        .reduce(BigDecimal.ZERO, BigDecimal::add);
    BigDecimal expectedNet = s.grossValue.add(adjSum);
    if (expectedNet.subtract(s.netTotal).abs().compareTo(new BigDecimal("0.01")) > 0) {
      problems.add("gross+adjustments=" + expectedNet + " != netTotal=" + s.netTotal);
    }

    if (!problems.isEmpty()) {
      System.err.println("WARN: Plausibilitätsfehler:");
      for (String p : problems) System.err.println("  - " + p);
    }
  }

  // --- CLI -----------------------------------------------------------------

  public static void main(String[] args) throws Exception {
    if (args.length < 1) {
      System.err.println("usage: IngKaufParser <pdf>");
      System.exit(2);
    }
    Settlement s = new IngKaufParser().parse(Paths.get(args[0]));
    ObjectMapper mapper = new ObjectMapper()
        .registerModule(new JavaTimeModule())
        .disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS)
        .enable(SerializationFeature.INDENT_OUTPUT);
    System.out.println(mapper.writeValueAsString(s));
  }
}
