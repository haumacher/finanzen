/*
 * Copyright (c) 2026 haumacher.de. All Rights Reserved
 */
package haumacher.de.finanzen.importer;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import com.top_logic.dob.identifier.ObjectKey;
import com.top_logic.knowledge.objects.KnowledgeItem;
import com.top_logic.knowledge.objects.KnowledgeObject;
import com.top_logic.knowledge.service.KnowledgeBase;
import com.top_logic.knowledge.service.PersistencyLayer;
import com.top_logic.knowledge.service.UpdateEvent;
import com.top_logic.knowledge.service.UpdateListener;
import com.top_logic.knowledge.service.db2.DBKnowledgeBase;
import com.top_logic.model.TLObject;

/**
 * Finds the postings a row key belongs to (<code>PostingSource.lineHash</code>) without reading all
 * sources for every import.
 *
 * <p>
 * This is a <b>cache</b>, not data: a map from row key to the sources that carry it, held in memory
 * per knowledge base. Nothing of it is stored; it is derived from the sources and can be dropped at
 * any time.
 * </p>
 * <ul>
 * <li><b>Built</b> on first use by reading all sources once (after a start of the application: the
 * one scan that remains).</li>
 * <li><b>Kept up to date</b> by every commit: the index listens to the knowledge base and takes
 * over the sources a commit created, changed or deleted. It is not rebuilt.</li>
 * <li><b>Checked at every lookup</b>: a source found by its key is asked again for its key and its
 * posting in the session of the caller, so an entry that is out of date for the caller (deleted or
 * changed in its transaction) never produces a wrong answer.</li>
 * </ul>
 *
 * <p>
 * The index knows committed sources only. The import therefore uses it only if its transaction
 * started without changes (what it creates itself it knows); otherwise {@link #scan()} reads the
 * sources as the transaction sees them.
 * </p>
 *
 * <p>
 * Why no query: all attributes of the model are stored in the generic attribute table of the
 * knowledge base, which has no index on values, see <code>doc/performance.md</code>.
 * </p>
 */
public final class RowKeyIndex implements UpdateListener {

	private static final String SOURCE = "PostingSource";

	private static RowKeyIndex _shared;

	private final KnowledgeBase _kb;

	/** The identifiers of the sources by row key, in the order they were found. */
	private final Map<String, Set<ObjectKey>> _sources = new HashMap<>();

	/** The row key each indexed source was indexed with. */
	private final Map<ObjectKey, String> _keys = new HashMap<>();

	private RowKeyIndex(KnowledgeBase kb) {
		_kb = kb;
	}

	/**
	 * Whether the current thread has changes in the knowledge base that are not committed: values
	 * derived from committed data do not see them.
	 */
	public static boolean hasUncommittedChanges() {
		KnowledgeBase kb = PersistencyLayer.getKnowledgeBase();
		return !(kb instanceof DBKnowledgeBase db) || db.hasUncommittedChanges();
	}

	/**
	 * The index of the committed sources, kept up to date by the commits.
	 */
	public static synchronized RowKeyIndex shared() {
		KnowledgeBase kb = PersistencyLayer.getKnowledgeBase();
		if (_shared != null && _shared._kb == kb) {
			return _shared;
		}
		if (_shared != null) {
			_shared._kb.removeUpdateListener(_shared);
			_shared = null;
		}
		RowKeyIndex index = new RowKeyIndex(kb);
		if (kb.getHistoryManager().getSessionRevision() < kb.getHistoryManager().getLastRevision()) {
			// This session does not see the newest commit yet and would miss its sources: the
			// index of this call is not kept.
			index.load();
			return index;
		}
		// Listening first: a commit during the scan is taken over by its event (taking over twice
		// does no harm, and every lookup checks what it finds).
		kb.addUpdateListener(index);
		index.load();
		_shared = index;
		return index;
	}

	/**
	 * An index of the sources as the current transaction sees them, not kept.
	 */
	public static RowKeyIndex scan() {
		RowKeyIndex index = new RowKeyIndex(PersistencyLayer.getKnowledgeBase());
		index.load();
		return index;
	}

	private synchronized void load() {
		for (TLObject source : Fin.all(SOURCE)) {
			if (source.tValid()) {
				put(source);
			}
		}
	}

	/** The number of indexed sources. */
	public synchronized int size() {
		return _keys.size();
	}

	/**
	 * The postings that have a source with the given row key, as the current session sees them.
	 */
	public synchronized List<TLObject> postings(String rowKey) {
		Set<ObjectKey> ids = rowKey == null ? null : _sources.get(rowKey);
		if (ids == null) {
			return List.of();
		}
		List<TLObject> result = new ArrayList<>();
		for (ObjectKey id : ids) {
			KnowledgeItem item = _kb.resolveObjectKey(id);
			TLObject source = item == null || !item.isAlive() ? null : item.getWrapper();
			if (source == null || !source.tValid() || !rowKey.equals(Fin.text(source, "lineHash"))) {
				continue;
			}
			TLObject posting = source.tContainer();
			if (posting != null && posting.tValid() && !result.contains(posting)) {
				result.add(posting);
			}
		}
		return result;
	}

	@Override
	public synchronized void notifyUpdate(KnowledgeBase kb, UpdateEvent event) {
		for (ObjectKey deleted : event.getDeletedObjectKeys()) {
			remove(deleted);
		}
		for (KnowledgeItem item : event.getCreatedObjects().values()) {
			update(item);
		}
		for (KnowledgeItem item : event.getUpdatedObjects().values()) {
			update(item);
		}
	}

	private void update(KnowledgeItem item) {
		if (!(item instanceof KnowledgeObject) || !item.isAlive()) {
			return;
		}
		TLObject object = item.getWrapper();
		if (object == null || object.tType() != Fin.type(SOURCE)) {
			return;
		}
		remove(object.tId());
		put(object);
	}

	private void put(TLObject source) {
		String key = Fin.text(source, "lineHash");
		if (key != null) {
			ObjectKey id = source.tId();
			_sources.computeIfAbsent(key, x -> new LinkedHashSet<>()).add(id);
			_keys.put(id, key);
		}
	}

	private void remove(ObjectKey id) {
		String key = _keys.remove(id);
		if (key != null) {
			Set<ObjectKey> ids = _sources.get(key);
			if (ids != null && ids.remove(id) && ids.isEmpty()) {
				_sources.remove(key);
			}
		}
	}
}
