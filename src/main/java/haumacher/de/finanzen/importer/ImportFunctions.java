/*
 * Copyright (c) 2026 haumacher.de. All Rights Reserved
 */
package haumacher.de.finanzen.importer;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;

import com.top_logic.basic.config.annotation.Mandatory;
import com.top_logic.basic.io.binary.BinaryData;
import com.top_logic.model.TLObject;
import com.top_logic.model.search.expr.config.operations.ScriptPrefix;
import com.top_logic.model.search.expr.config.operations.SideEffectFree;
import com.top_logic.model.search.expr.config.operations.TLScriptFunctions;

import haumacher.de.finanzen.receipt.Receipts;

/**
 * The import pipeline as TL-Script functions for the commands of the views: every public static
 * method is the function <code>finImport</code> + its capitalized name.
 *
 * <p>
 * The functions change data in transactions of their own. They are called outside of a transaction
 * (an <code>&lt;execute-script&gt;</code> that is not nested in a
 * <code>&lt;with-transaction&gt;</code>).
 * </p>
 */
@ScriptPrefix(ImportFunctions.PREFIX)
public class ImportFunctions extends TLScriptFunctions {

	/**
	 * The common prefix of the names of the import functions.
	 */
	public static final String PREFIX = "finImport";

	/**
	 * The document that was created for the same content as the given file.
	 *
	 * @param file
	 *        An uploaded file.
	 * @return The document, nothing if the content was never uploaded.
	 */
	public static TLObject existing(@Mandatory BinaryData file) {
		return new DocumentImporter().findByContent(bytes(file));
	}

	/**
	 * Creates the document for an uploaded file and imports it at once. A file whose content was
	 * uploaded before creates nothing.
	 *
	 * @param file
	 *        An uploaded file.
	 * @return The document, new or existing.
	 */
	public static TLObject upload(@Mandatory BinaryData file) {
		return new DocumentImporter().upload(file.getName(), file.getContentType(), bytes(file));
	}

	/**
	 * Imports a document again: parses it and books the result in place of the result of the
	 * earlier import.
	 *
	 * @param document
	 *        A <code>finanzen:Document</code>.
	 * @return The document.
	 */
	public static TLObject run(@Mandatory TLObject document) {
		new DocumentImporter().importDocument(document);
		return document;
	}

	/**
	 * Imports several documents again, the oldest statement first, see
	 * {@link DocumentImporter#importDocuments(Collection)}. Receipts and documents without file are
	 * left out.
	 *
	 * @param documents
	 *        One or several <code>finanzen:Document</code>s.
	 * @return The documents that were imported.
	 */
	public static List<TLObject> runAll(@Mandatory Object documents) {
		List<TLObject> list = new ArrayList<>();
		for (Object document : documents instanceof Collection<?> collection ? collection : List.of(documents)) {
			list.add((TLObject) document);
		}
		return new DocumentImporter().importDocuments(list);
	}

	/**
	 * Creates the document for a file uploaded in the view of an account and imports it at once: the
	 * document belongs to that account. A document that does not name its account is booked on it; an
	 * account without identifier gets the one the document names.
	 *
	 * @param file
	 *        An uploaded file.
	 * @param account
	 *        The <code>finanzen:Account</code> the file was uploaded into.
	 * @return The document, new or existing.
	 */
	public static TLObject uploadInto(@Mandatory BinaryData file, @Mandatory TLObject account) {
		return new DocumentImporter().upload(file.getName(), file.getContentType(), bytes(file), account);
	}

	/**
	 * Says which account a document belongs to and imports it again.
	 *
	 * @param document
	 *        A <code>finanzen:Document</code>.
	 * @param account
	 *        The <code>finanzen:Account</code>; nothing to let the import find the account by the
	 *        identifier the document names.
	 * @return The document.
	 */
	public static TLObject assignAccount(@Mandatory TLObject document, TLObject account) {
		new DocumentImporter().assignAccount(document, account);
		return document;
	}

	/**
	 * Creates the accounts for the identifiers the import of a document found no account for, as its
	 * missing identifiers describe them, and imports the document again. An identifier with an
	 * existing account chosen is given to that account; one that an account has by now is skipped.
	 *
	 * @param document
	 *        A <code>finanzen:Document</code>.
	 * @return The document.
	 */
	public static TLObject createAccounts(@Mandatory TLObject document) {
		new DocumentImporter().createAccounts(document);
		return document;
	}

	/**
	 * Decides a possible duplicate and imports its document again.
	 *
	 * @param duplicate
	 *        A <code>finanzen:PossibleDuplicate</code>.
	 * @param target
	 *        The candidate posting the line is the same booking as; nothing if the line is a booking
	 *        of its own.
	 * @return The document of the line.
	 */
	public static TLObject decide(@Mandatory TLObject duplicate, TLObject target) {
		TLObject document = duplicate.tContainer();
		new DocumentImporter().decide(duplicate, target);
		return document;
	}

	/**
	 * Takes the snapshots of a document over as opening balances: imports it again and books what
	 * the books lack to its snapshots as transactions of the kind <code>Opening</code>, see
	 * {@link DocumentImporter#openingBalances(TLObject)}. What was done is in the
	 * <code>importNote</code> of the document.
	 *
	 * @param document
	 *        A <code>finanzen:Document</code>.
	 * @return The document.
	 */
	public static TLObject openingBalances(@Mandatory TLObject document) {
		new DocumentImporter().openingBalances(document);
		return document;
	}

	/**
	 * Creates the document for an uploaded receipt (an invoice, a voucher) and lets the assistant
	 * read it at once: no parser script is tried. The result is a proposal at the document, nothing
	 * is booked. A file whose content was uploaded before creates nothing.
	 *
	 * @param file
	 *        An uploaded file.
	 * @param account
	 *        The <code>finanzen:Account</code> the receipt was uploaded into; nothing to let the
	 *        identifiers the receipt names decide.
	 * @return The document, new or existing.
	 */
	public static TLObject uploadReceipt(@Mandatory BinaryData file, TLObject account) {
		return new DocumentImporter().upload(file.getName(), file.getContentType(), bytes(file), account, true);
	}

	/**
	 * Marks a document as a receipt and lets the assistant read it: no parser script is tried. The
	 * result is a proposal at the document, nothing is booked. A receipt whose proposal was accepted
	 * is left as it is.
	 *
	 * @param document
	 *        A <code>finanzen:Document</code>.
	 * @return The document.
	 */
	public static TLObject readReceipt(@Mandatory TLObject document) {
		new DocumentImporter().markReceipt(document);
		return document;
	}

	/**
	 * Accepts the proposal of the assistant for a receipt and books it: the payment the proposal
	 * names gets the posting on the account of the document and the receipt as attachment; without
	 * a payment a new one-sided transaction on that account is booked. Fails with the reason, if the
	 * proposal cannot be accepted; nothing is booked then.
	 *
	 * @param document
	 *        A <code>finanzen:Document</code> with a proposal.
	 * @param payment
	 *        The open <code>finanzen:Transaction</code> to complete instead of the proposed one;
	 *        nothing for the proposed one.
	 * @return The document.
	 */
	public static TLObject accept(@Mandatory TLObject document, TLObject payment) {
		Receipts.accept(document, payment, false);
		return document;
	}

	/**
	 * Accepts the proposal of the assistant for a receipt as a new booking, whatever payments fit: a
	 * new one-sided transaction on the account of the document with the receipt attached.
	 *
	 * @param document
	 *        A <code>finanzen:Document</code> with a proposal.
	 * @return The document.
	 */
	public static TLObject acceptNew(@Mandatory TLObject document) {
		Receipts.accept(document, null, true);
		return document;
	}

	/**
	 * Why the proposal of the assistant for a document cannot be accepted.
	 *
	 * @param document
	 *        A <code>finanzen:Document</code>.
	 * @param payment
	 *        The open <code>finanzen:Transaction</code> to complete instead of the proposed one;
	 *        nothing for the proposed one.
	 * @param asNew
	 *        Whether the proposal is to be accepted as a new booking.
	 * @return The reason in the language of the user, nothing if the proposal can be accepted.
	 */
	@SideEffectFree
	public static String acceptRefusal(TLObject document, TLObject payment, boolean asNew) {
		return Receipts.refusal(document, payment, asNew);
	}

	/**
	 * Rejects the proposal of the assistant for a receipt: nothing is booked.
	 *
	 * @param document
	 *        A <code>finanzen:Document</code> with a proposal.
	 * @return The document.
	 */
	public static TLObject reject(@Mandatory TLObject document) {
		Receipts.reject(document);
		return document;
	}

	private static byte[] bytes(BinaryData file) {
		try (InputStream in = file.getStream()) {
			return in.readAllBytes();
		} catch (IOException ex) {
			throw new UncheckedIOException(ex);
		}
	}

	/**
	 * What the shares of a snapshot position cost according to the books, at the end of its day.
	 *
	 * @param position
	 *        The <code>finanzen:SnapshotPosition</code>.
	 */
	@SideEffectFree
	public static double bookedCost(@Mandatory TLObject position) {
		return StatedCosts.booked(position);
	}

	/**
	 * The cost the bank states for a snapshot position minus the one of the books, nothing if the bank
	 * states none.
	 *
	 * @param position
	 *        The <code>finanzen:SnapshotPosition</code>.
	 */
	@SideEffectFree
	public static Double costDifference(@Mandatory TLObject position) {
		return StatedCosts.difference(position);
	}

	/**
	 * Why the cost the bank states for a snapshot position cannot be taken over, nothing if it can.
	 *
	 * @param position
	 *        The <code>finanzen:SnapshotPosition</code>.
	 */
	@SideEffectFree
	public static String costRefusal(@Mandatory TLObject position) {
		return StatedCosts.refusal(position);
	}

	/**
	 * Takes over what the bank states as cost of the given snapshot positions, see
	 * {@link StatedCosts}. Commits by itself.
	 *
	 * @param positions
	 *        The <code>finanzen:SnapshotPosition</code>s.
	 * @return The number of positions whose cost was changed.
	 */
	public static double takeCosts(@Mandatory Object positions) {
		List<TLObject> list = new ArrayList<>();
		for (Object position : positions instanceof Collection<?> all ? all : List.of(positions)) {
			list.add((TLObject) position);
		}
		return StatedCosts.take(list, new DocumentImporter());
	}
}
