/*
 * Copyright (c) 2026 haumacher.de. All Rights Reserved
 */
package haumacher.de.finanzen.ledger;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.Date;
import java.util.List;

import com.top_logic.model.TLObject;

import haumacher.de.finanzen.importer.Fin;

/**
 * The order of the postings of an account, wherever its lines are listed or summed up one after the
 * other (the ledger, the comparison with the balance a statement states per line). Nothing of it is
 * stored: a running balance is computed from the postings in this order.
 *
 * <ol>
 * <li>By day: the day the bank booked the posting (<code>bookingDate</code>), or else the day of
 * its transaction (<code>executedAt</code>).</li>
 * <li>Within a day by source document: the lines of the document uploaded first come first; a
 * posting without source (entered by hand) comes after them. Lines of one day from different
 * documents have no order the bank defined; this one is a convention.</li>
 * <li>Within a document by the position of the line in the document counted from its oldest line; a
 * posting without one comes last.</li>
 * </ol>
 *
 * <p>
 * The source document and the line are those of the first source of a posting, the document it was
 * booked from ({@link PostingSources}): a document that states the same booking later does not move
 * it.
 * </p>
 */
public final class PostingOrder {

	/** The order of the postings of an account, see {@link PostingOrder}. */
	public static final Comparator<TLObject> CHRONOLOGICAL = Comparator
		.comparing(PostingOrder::day, Comparator.nullsLast(Comparator.naturalOrder()))
		.thenComparing(PostingOrder::uploadedAt, Comparator.nullsLast(Comparator.naturalOrder()))
		.thenComparing(PostingOrder::documentKey, Comparator.nullsLast(Comparator.naturalOrder()))
		.thenComparing(PostingOrder::line, Comparator.nullsLast(Comparator.naturalOrder()));

	private PostingOrder() {
		// Static functions only.
	}

	/**
	 * What decides the place of a posting in the order, read once: comparing two postings through
	 * {@link #CHRONOLOGICAL} reads the dates, the sources and the documents of both again for every
	 * comparison, which makes sorting a long ledger slow.
	 *
	 * @param posting
	 *        The posting.
	 * @param day
	 *        {@link PostingOrder#day(TLObject)}.
	 * @param uploadedAt
	 *        {@link PostingOrder#uploadedAt(TLObject)}.
	 * @param documentKey
	 *        The content hash of the document the posting was booked from.
	 * @param line
	 *        The position of the line in that document.
	 */
	public record Key(TLObject posting, LocalDate day, Date uploadedAt, String documentKey, Integer line) {

		/** The order of {@link PostingOrder#CHRONOLOGICAL} on keys. */
		public static final Comparator<Key> ORDER = Comparator
			.comparing(Key::day, Comparator.nullsLast(Comparator.naturalOrder()))
			.thenComparing(Key::uploadedAt, Comparator.nullsLast(Comparator.naturalOrder()))
			.thenComparing(Key::documentKey, Comparator.nullsLast(Comparator.naturalOrder()))
			.thenComparing(Key::line, Comparator.nullsLast(Comparator.naturalOrder()));

		/** Reads the key of a posting. */
		public static Key of(TLObject posting) {
			TLObject source = PostingSources.first(posting);
			TLObject document = source == null ? null : (TLObject) source.tValueByName("document");
			Number line = source == null ? null : (Number) source.tValueByName("line");
			return new Key(posting, PostingOrder.day(posting),
				document == null ? null : (Date) document.tValueByName("uploadedAt"),
				document == null ? null : (String) document.tValueByName("contentHash"),
				line == null ? null : Integer.valueOf(line.intValue()));
		}
	}

	/**
	 * The given postings in {@link #CHRONOLOGICAL} order; postings equal in it keep their order.
	 */
	public static List<TLObject> sorted(Collection<? extends TLObject> postings) {
		List<Key> keys = new ArrayList<>(postings.size());
		for (TLObject posting : postings) {
			keys.add(Key.of(posting));
		}
		keys.sort(Key.ORDER);
		List<TLObject> result = new ArrayList<>(keys.size());
		for (Key key : keys) {
			result.add(key.posting());
		}
		return result;
	}

	/**
	 * The day a posting counts at: the day the bank booked it, or else the day of its transaction.
	 *
	 * @return The day, <code>null</code> for a posting without booking date and transaction.
	 */
	public static LocalDate day(TLObject posting) {
		LocalDate day = Fin.day((Date) posting.tValueByName("bookingDate"));
		if (day != null) {
			return day;
		}
		TLObject transaction = posting.tContainer();
		return transaction == null ? null : Fin.day((Date) transaction.tValueByName("executedAt"));
	}

	/**
	 * The time the document a posting was booked from was uploaded.
	 *
	 * @return The time, <code>null</code> for a posting without source.
	 */
	public static Date uploadedAt(TLObject posting) {
		TLObject document = PostingSources.firstDocument(posting);
		return document == null ? null : (Date) document.tValueByName("uploadedAt");
	}

	/** Keeps the lines of documents uploaded at the same time apart. */
	private static String documentKey(TLObject posting) {
		TLObject document = PostingSources.firstDocument(posting);
		return document == null ? null : (String) document.tValueByName("contentHash");
	}

	private static Integer line(TLObject posting) {
		return PostingSources.firstLine(posting);
	}
}
