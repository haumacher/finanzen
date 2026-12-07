/*
 * Copyright (c) 2026 haumacher.de. All Rights Reserved
 */
package haumacher.de.finanzen.parser;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;

/**
 * The text of all pages of a PDF document: the value a parser script receives.
 *
 * <p>
 * The text is read completely when loading; the object is immutable and holds no reference to the
 * PDF.
 * </p>
 */
public final class DocumentText {

	private final List<PageText> _pages;

	private DocumentText(List<PageText> pages) {
		_pages = List.copyOf(pages);
	}

	/**
	 * Creates a {@link DocumentText} from already read pages.
	 */
	public static DocumentText of(List<PageText> pages) {
		return new DocumentText(pages);
	}

	/**
	 * Reads the text of the given PDF.
	 *
	 * @param pdf
	 *        The content of a PDF file.
	 * @throws IOException
	 *         If the content is no readable PDF.
	 */
	public static DocumentText load(byte[] pdf) throws IOException {
		try (PDDocument doc = Loader.loadPDF(pdf)) {
			List<PageText> pages = new ArrayList<>();
			for (int n = 0, cnt = doc.getNumberOfPages(); n < cnt; n++) {
				pages.add(PageText.of(doc, n));
			}
			return new DocumentText(pages);
		}
	}

	/**
	 * The pages of the document.
	 */
	public List<PageText> pages() {
		return _pages;
	}

	/**
	 * The page with the given zero-based index.
	 *
	 * @throws ParseBlockException
	 *         If the document has no such page.
	 */
	public PageText page(int index) {
		if (index < 0 || index >= _pages.size()) {
			throw new ParseBlockException(
				"No page with index " + index + ": the document has " + _pages.size() + " page(s)");
		}
		return _pages.get(index);
	}
}
