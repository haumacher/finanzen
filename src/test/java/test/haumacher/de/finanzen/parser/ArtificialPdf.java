/*
 * Copyright (c) 2026 haumacher.de. All Rights Reserved
 */
package test.haumacher.de.finanzen.parser;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.ArrayList;
import java.util.List;

import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.font.PDFont;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.apache.pdfbox.pdmodel.font.Standard14Fonts;

/**
 * Builder for an artificial one-page PDF from a readable layout description: texts at positions.
 *
 * <p>
 * The coordinates are those of the parser blocks: points from the top left corner of the page, y
 * being the base line of the text.
 * </p>
 */
public class ArtificialPdf {

	/** Width of the page in points. */
	public static final float WIDTH = 595.2f;

	/** Height of the page in points. */
	public static final float HEIGHT = 841.8f;

	private static final float FONT_SIZE = 9f;

	private record Placed(float x, float y, String text) {
		// Pure data.
	}

	private final PDFont _font = new PDType1Font(Standard14Fonts.FontName.HELVETICA);

	private final List<Placed> _texts = new ArrayList<>();

	/**
	 * Places a text as one run starting at the given position.
	 */
	public ArtificialPdf text(float x, float y, String text) {
		_texts.add(new Placed(x, y, text));
		return this;
	}

	/**
	 * Places a text as one run ending at the given horizontal position, like a right-aligned
	 * number.
	 */
	public ArtificialPdf right(float xRight, float y, String text) {
		return text(xRight - width(text), y, text);
	}

	/**
	 * Places a text word by word, so that each word is a run of its own, like running text.
	 */
	public ArtificialPdf words(float x, float y, String text) {
		float pos = x;
		for (String word : text.split(" ")) {
			text(pos, y, word);
			pos += width(word) + width(" ");
		}
		return this;
	}

	private float width(String text) {
		try {
			return _font.getStringWidth(text) / 1000f * FONT_SIZE;
		} catch (IOException ex) {
			throw new UncheckedIOException(ex);
		}
	}

	/**
	 * Creates the PDF file.
	 */
	public byte[] toPdf() {
		try (PDDocument doc = new PDDocument()) {
			PDPage page = new PDPage(new PDRectangle(WIDTH, HEIGHT));
			doc.addPage(page);
			try (PDPageContentStream out = new PDPageContentStream(doc, page)) {
				for (Placed placed : _texts) {
					out.beginText();
					out.setFont(_font, FONT_SIZE);
					out.newLineAtOffset(placed.x(), HEIGHT - placed.y());
					out.showText(placed.text());
					out.endText();
				}
			}
			ByteArrayOutputStream buffer = new ByteArrayOutputStream();
			doc.save(buffer);
			return buffer.toByteArray();
		} catch (IOException ex) {
			throw new UncheckedIOException(ex);
		}
	}
}
