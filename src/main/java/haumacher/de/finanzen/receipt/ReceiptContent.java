/*
 * Copyright (c) 2026 haumacher.de. All Rights Reserved
 */
package haumacher.de.finanzen.receipt;

import java.awt.geom.Rectangle2D;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;

import javax.imageio.ImageIO;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.rendering.ImageType;
import org.apache.pdfbox.rendering.PDFRenderer;

import com.top_logic.basic.config.ConfigurationItem;
import com.top_logic.basic.config.annotation.Name;
import com.top_logic.basic.config.annotation.defaults.FormattedDefault;
import com.top_logic.basic.io.binary.BinaryData;
import com.top_logic.basic.io.binary.BinaryDataFactory;

import haumacher.de.finanzen.parser.DocumentText;
import haumacher.de.finanzen.parser.PageText;
import haumacher.de.finanzen.parser.PageText.TextRun;

/**
 * The form a receipt is sent to the model in.
 *
 * <p>
 * No model reads the PDF format: whoever accepts a PDF for a model turns each page into its text and
 * an image. Not every server does that, therefore the application does it: the text gives the exact
 * characters, the image the layout, logos and what is no text. A page without text (a scan) is an
 * image only, in a higher resolution.
 * </p>
 *
 * <p>
 * A receipt is sent completely or not at all: the total may be on any page.
 * </p>
 */
public final class ReceiptContent {

	/** How a PDF is sent to the model. */
	public enum PdfInput {
		/** Text and image of each page; for every model that reads images. */
		convert,

		/** The file itself; for a service that converts it on its own. */
		file;
	}

	/** Settings of sending receipts to the model. */
	public interface Config extends ConfigurationItem {

		/** How a PDF is sent to the model. */
		@Name("pdf-input")
		@FormattedDefault("convert")
		PdfInput getPdfInput();
	}

	/** More pages are no receipt; a model would need minutes for them. */
	static final int MAX_PAGES = 20;

	/** The number of pages with text that are sent as image, too: the first ones, and the last one. */
	static final int MAX_IMAGES = 6;

	/** A page with less text is taken for a scan, e.g. with the stamp of the scanner. */
	private static final int SCAN_TEXT = 100;

	private static final float TEXT_DPI = 110;

	private static final float SCAN_DPI = 170;

	/** The longest edge of an image in pixels, also for a poster. */
	private static final float MAX_EDGE = 2200;

	/** A larger PNG (a photo) is sent as JPEG. */
	private static final int MAX_PNG = 500_000;

	private ReceiptContent() {
		// Static functions only.
	}

	/**
	 * The parts of the message for the given file.
	 *
	 * @param file
	 *        The receipt, a PDF or an image.
	 * @param pdfInput
	 *        How a PDF is sent.
	 * @return Texts and files in the order of the pages.
	 * @throws ReceiptReadException
	 *         If the PDF cannot be opened or is too long.
	 */
	public static List<Object> parts(BinaryData file, PdfInput pdfInput) throws ReceiptReadException {
		byte[] content;
		try (InputStream in = file.getStream()) {
			content = in.readAllBytes();
		} catch (IOException ex) {
			throw new ReceiptReadException(Receipts.text("unreadable", "The file cannot be opened."));
		}
		if (pdfInput == PdfInput.file || !DocumentText.looksLikePdf(content, file.getName())) {
			return List.of(file);
		}

		List<Object> result = new ArrayList<>();
		try (PDDocument pdf = Loader.loadPDF(content)) {
			int pages = pdf.getNumberOfPages();
			if (pages > MAX_PAGES) {
				throw new ReceiptReadException(Receipts.text("tooLong",
					"The document has {0} pages, at most {1} are read as receipt.", Integer.valueOf(pages),
					Integer.valueOf(MAX_PAGES)));
			}
			PDFRenderer renderer = new PDFRenderer(pdf);
			for (int n = 0; n < pages; n++) {
				String text = layout(PageText.of(pdf, n));
				boolean scan = text.replaceAll("\\s+", "").length() < SCAN_TEXT;
				String page = "Page " + (n + 1) + " of " + pages;
				if (!text.isBlank()) {
					result.add(page + ", its text:\n" + text);
				}
				if (scan || n < MAX_IMAGES - 1 || n == pages - 1) {
					result.add(page + ", its image:");
					result.add(image(renderer, pdf.getPage(n).getCropBox(), n, scan ? SCAN_DPI : TEXT_DPI));
				}
			}
		} catch (IOException ex) {
			throw new ReceiptReadException(Receipts.text("unreadable", "The file cannot be opened."));
		}
		return result;
	}

	private static BinaryData image(PDFRenderer renderer, PDRectangle box, int page, float dpi) throws IOException {
		float edge = Math.max(1, Math.max(box.getWidth(), box.getHeight()));
		BufferedImage image = renderer.renderImage(page, Math.min(dpi / 72, MAX_EDGE / edge), ImageType.RGB);
		byte[] png = write(image, "png");
		return png.length <= MAX_PNG ? BinaryDataFactory.createBinaryData(png, "image/png", "page-" + (page + 1) + ".png")
			: BinaryDataFactory.createBinaryData(write(image, "jpg"), "image/jpeg", "page-" + (page + 1) + ".jpg");
	}

	private static byte[] write(BufferedImage image, String format) throws IOException {
		ByteArrayOutputStream out = new ByteArrayOutputStream();
		if (!ImageIO.write(image, format, out)) {
			throw new IOException("No writer for " + format);
		}
		return out.toByteArray();
	}

	/**
	 * The text of a page with its columns: each run starts at the column of its position, so that the
	 * amounts of a table stay below each other.
	 */
	static String layout(PageText page) {
		double characters = 0;
		double width = 0;
		for (TextRun run : page.runs()) {
			characters += run.text().length();
			width += run.w();
		}
		double unit = characters == 0 || width <= 0 ? 5 : Math.max(2, width / characters);

		StringBuilder result = new StringBuilder();
		for (List<TextRun> line : page.linesInRegion(
			new Rectangle2D.Float(0, 0, page.width(), page.height()))) {
			StringBuilder text = new StringBuilder();
			for (TextRun run : line) {
				if (run.text().isBlank()) {
					continue;
				}
				int column = (int) Math.round(Math.max(0, run.x()) / unit);
				if (text.length() > 0) {
					text.append(' ');
				}
				while (text.length() < column) {
					text.append(' ');
				}
				text.append(run.text().strip());
			}
			if (text.length() > 0) {
				result.append(text).append('\n');
			}
		}
		return result.toString();
	}
}
