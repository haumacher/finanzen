/*
 * Copyright (c) 2026 haumacher.de. All Rights Reserved
 */
package test.haumacher.de.finanzen.receipt;

import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.List;

import javax.imageio.ImageIO;

import junit.framework.Test;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.graphics.image.LosslessFactory;
import org.apache.pdfbox.rendering.PDFRenderer;

import test.com.top_logic.basic.BasicTestCase;
import test.com.top_logic.knowledge.KBSetup;
import test.haumacher.de.finanzen.parser.ArtificialPdf;

import com.top_logic.basic.io.binary.BinaryData;
import com.top_logic.basic.io.binary.BinaryDataFactory;

import haumacher.de.finanzen.receipt.ReceiptContent;
import haumacher.de.finanzen.receipt.ReceiptContent.PdfInput;
import haumacher.de.finanzen.receipt.ReceiptReadException;

/**
 * Test of {@link ReceiptContent}: what is sent to the model for receipts with text, scans, long and
 * broken files.
 */
@SuppressWarnings("javadoc")
public class TestReceiptContent extends BasicTestCase {

	/** An invented invoice with a table. */
	static ArtificialPdf invoice() {
		ArtificialPdf pdf = new ArtificialPdf();
		pdf.text(70, 80, "Werkstatt Beispiel GmbH").text(70, 110, "Rechnung RE-2031-7").text(380, 110, "02.09.2031");
		pdf.text(70, 125, "Kennzeichen X-QZ 4711");
		pdf.text(70, 160, "Leistung").right(400, 160, "Menge").right(520, 160, "Betrag");
		pdf.text(70, 175, "Inspektion").right(400, 175, "1").right(520, 175, "249,00");
		pdf.text(70, 190, "Motoröl 5W-30, Liter").right(400, 190, "4,5").right(520, 190, "114,11");
		pdf.text(70, 215, "Umsatzsteuer 19 %").right(520, 215, "68,99").text(70, 230, "Gesamtbetrag EUR").right(520, 230, "432,10");
		return pdf;
	}

	/** The invoice as a scan: one picture, no text. */
	static byte[] scan() throws IOException {
		try (PDDocument source = Loader.loadPDF(invoice().toPdf()); PDDocument result = new PDDocument()) {
			BufferedImage picture = new PDFRenderer(source).renderImageWithDPI(0, 150);
			PDPage page = new PDPage(source.getPage(0).getMediaBox());
			result.addPage(page);
			try (PDPageContentStream out = new PDPageContentStream(result, page)) {
				out.drawImage(LosslessFactory.createFromImage(result, picture), 0, 0, page.getMediaBox().getWidth(),
					page.getMediaBox().getHeight());
			}
			ByteArrayOutputStream bytes = new ByteArrayOutputStream();
			result.save(bytes);
			return bytes.toByteArray();
		}
	}

	static BinaryData file(byte[] content, String name) {
		return BinaryDataFactory.createBinaryData(content, BinaryData.CONTENT_TYPE_OCTET_STREAM, name);
	}

	public void testTextKeepsItsColumns() throws Exception {
		List<Object> parts = ReceiptContent.parts(file(invoice().toPdf(), "r.pdf"), PdfInput.convert);

		assertEquals(3, parts.size());
		String text = (String) parts.get(0);
		assertTrue(text, text.startsWith("Page 1 of 1, its text:\n"));
		List<String> lines = text.lines().toList();
		int end = line(lines, "Leistung").length();
		assertTrue(text, line(lines, "Leistung").matches("\\s*Leistung {5,}Menge {3,}Betrag"));
		assertTrue(text, Math.abs(end - line(lines, "Motoröl").length()) <= 2);
		assertTrue(text, Math.abs(end - line(lines, "Gesamtbetrag").length()) <= 2);
		assertEquals("Page 1 of 1, its image:", parts.get(1));
		assertImage(parts.get(2), 1286);
	}

	private static String line(List<String> lines, String start) {
		return lines.stream().filter(line -> line.strip().startsWith(start)).findFirst().orElseThrow();
	}

	/** A scan has no text, its image has a higher resolution. */
	public void testScan() throws Exception {
		List<Object> parts = ReceiptContent.parts(file(scan(), "scan.pdf"), PdfInput.convert);
		assertEquals(2, parts.size());
		assertEquals("Page 1 of 1, its image:", parts.get(0));
		assertImage(parts.get(1), 1987);
	}

	/** The text of all pages, and the images of the first ones and the last one. */
	public void testManyPages() throws Exception {
		ArtificialPdf pdf = new ArtificialPdf();
		for (int n = 1; n <= 10; n++) {
			if (n > 1) {
				pdf.newPage();
			}
			for (int y = 100; y < 400; y += 20) {
				pdf.text(70, y, "Einzelverbindung Nummer " + n + " ohne Berechnung");
			}
		}
		List<Object> parts = ReceiptContent.parts(file(pdf.toPdf(), "r.pdf"), PdfInput.convert);
		assertEquals(10, parts.stream().filter(part -> part instanceof String text && text.contains("its text")).count());
		assertEquals(6, parts.stream().filter(BinaryData.class::isInstance).count());
		assertEquals("Page 10 of 10, its image:", parts.get(parts.size() - 2));

		for (int n = 11; n <= 21; n++) {
			pdf.newPage();
		}
		assertRefused(file(pdf.toPdf(), "r.pdf"), "21");
	}

	public void testOtherFiles() throws Exception {
		BinaryData pdf = file(invoice().toPdf(), "r.pdf");
		assertEquals(List.of(pdf), ReceiptContent.parts(pdf, PdfInput.file));
		BinaryData photo = file(new byte[] { 1, 2, 3 }, "photo.jpg");
		assertEquals(List.of(photo), ReceiptContent.parts(photo, PdfInput.convert));
		assertRefused(file("%PDF-1.4 broken".getBytes(), "r.pdf"), "");
	}

	private static void assertRefused(BinaryData file, String message) {
		try {
			ReceiptContent.parts(file, PdfInput.convert);
			fail("Converted");
		} catch (ReceiptReadException ex) {
			assertTrue(ex.getMessage(), ex.getMessage().contains(message));
		}
	}

	private static void assertImage(Object part, int height) throws IOException {
		BinaryData image = (BinaryData) part;
		assertEquals("image/png", image.getContentType());
		try (InputStream in = image.getStream()) {
			assertEquals(height, ImageIO.read(in).getHeight(), 2);
		}
	}

	public static Test suite() {
		return KBSetup.getSingleKBTest(TestReceiptContent.class);
	}
}
