/*
 * Copyright (c) 2026 haumacher.de. All Rights Reserved
 */
package haumacher.de.finanzen.ledger;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

import com.top_logic.model.TLObject;

import haumacher.de.finanzen.importer.Fin;

/**
 * Where a posting came from: its <code>finanzen:PostingSource</code>s, one per document that states
 * the movement.
 *
 * <p>
 * The same booking arrives from several documents: from overlapping exports of one format, and from
 * different formats (a CSV export and a PDF statement of the same account). A posting has one source
 * per document, each with the position of the line in that document (<code>line</code>) and the
 * identity of the line in the format of the document (<code>lineHash</code>). The <b>first</b>
 * source is the document the posting was booked from; it never changes and it is the one that orders
 * the postings of a day ({@link PostingOrder}). A posting entered by hand has no source.
 * </p>
 */
public final class PostingSources {

	private PostingSources() {
		// Static functions only.
	}

	/**
	 * The sources of a posting in the order they were recorded.
	 */
	public static List<TLObject> of(TLObject posting) {
		return new ArrayList<>(Fin.list(posting, "sources"));
	}

	/**
	 * The source a posting was booked from.
	 *
	 * @return The source, <code>null</code> for a posting entered by hand.
	 */
	public static TLObject first(TLObject posting) {
		for (TLObject source : Fin.list(posting, "sources")) {
			return source;
		}
		return null;
	}

	/**
	 * The document a posting was booked from.
	 *
	 * @return The document, <code>null</code> for a posting entered by hand.
	 */
	public static TLObject firstDocument(TLObject posting) {
		TLObject source = first(posting);
		return source == null ? null : (TLObject) source.tValueByName("document");
	}

	/**
	 * The position of the line of a posting in the document it was booked from.
	 *
	 * @return The position, <code>null</code> if there is none.
	 */
	public static Integer firstLine(TLObject posting) {
		TLObject source = first(posting);
		Number line = source == null ? null : (Number) source.tValueByName("line");
		return line == null ? null : Integer.valueOf(line.intValue());
	}

	/**
	 * The source of a posting that names the given document.
	 *
	 * @return The source, <code>null</code> if the document does not state the posting.
	 */
	public static TLObject of(TLObject posting, TLObject document) {
		for (TLObject source : Fin.list(posting, "sources")) {
			if (source.tValueByName("document") == document) {
				return source;
			}
		}
		return null;
	}

	/**
	 * The row keys of a posting: the keys of its line in the formats of its sources.
	 */
	public static Set<String> keys(TLObject posting) {
		Set<String> result = new LinkedHashSet<>();
		for (TLObject source : Fin.list(posting, "sources")) {
			String key = Fin.text(source, "lineHash");
			if (key != null) {
				result.add(key);
			}
		}
		return result;
	}

	/**
	 * The postings a document states: those with a source naming it.
	 */
	public static List<TLObject> postingsOf(TLObject document) {
		Set<TLObject> result = new LinkedHashSet<>();
		for (TLObject source : Fin.referers(document, "PostingSource", "document")) {
			TLObject posting = source.tValid() ? source.tContainer() : null;
			if (posting != null && posting.tValid()) {
				result.add(posting);
			}
		}
		return new ArrayList<>(result);
	}

	/**
	 * The transactions of a document: those with a posting the document states.
	 */
	public static List<TLObject> transactionsOf(TLObject document) {
		Set<TLObject> result = new LinkedHashSet<>();
		for (TLObject posting : postingsOf(document)) {
			TLObject transaction = posting.tContainer();
			if (transaction != null) {
				result.add(transaction);
			}
		}
		return new ArrayList<>(result);
	}
}
