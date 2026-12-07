/*
 * Copyright (c) 2026 haumacher.de. All Rights Reserved
 */
package haumacher.de.finanzen.importer;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.Calendar;
import java.util.Collection;
import java.util.Date;
import java.util.List;
import java.util.Set;

import com.top_logic.basic.time.CalendarUtil;
import com.top_logic.element.meta.MetaElementUtil;
import com.top_logic.model.TLClass;
import com.top_logic.model.TLClassifier;
import com.top_logic.model.TLEnumeration;
import com.top_logic.model.TLObject;
import com.top_logic.model.TLReference;
import com.top_logic.model.util.TLModelUtil;
import com.top_logic.util.model.ModelService;

/**
 * Access to the objects of the model module <code>finanzen</code> through the generic model API (the
 * application generates no wrapper classes).
 */
public final class Fin {

	/** Name of the model module. */
	public static final String MODULE = "finanzen";

	private Fin() {
		// No instances.
	}

	/**
	 * The class of the module with the given name.
	 */
	public static TLClass type(String name) {
		return (TLClass) TLModelUtil.findType(MODULE, name);
	}

	/**
	 * The classifier of an enumeration of the module.
	 *
	 * @return The classifier, <code>null</code> if the enumeration has none with the given name.
	 */
	public static TLClassifier classifier(String enumeration, String name) {
		return ((TLEnumeration) TLModelUtil.findType(MODULE, enumeration)).getClassifier(name);
	}

	/**
	 * All objects of the class with the given name.
	 */
	public static List<TLObject> all(String type) {
		return MetaElementUtil.getAllInstancesOf(type(type), TLObject.class);
	}

	/**
	 * Creates an object of the class with the given name. Must be called in a transaction.
	 */
	public static TLObject create(String type) {
		return ModelService.getInstance().getFactory().createObject(type(type));
	}

	/**
	 * The objects of the given class that point to the target with the given reference.
	 */
	public static Set<? extends TLObject> referers(TLObject target, String type, String reference) {
		return target.tReferers((TLReference) type(type).getPart(reference));
	}

	/**
	 * The values of a multiple reference.
	 */
	public static Collection<? extends TLObject> list(TLObject object, String reference) {
		@SuppressWarnings("unchecked")
		Collection<? extends TLObject> values = (Collection<? extends TLObject>) object.tValueByName(reference);
		return values == null ? List.of() : values;
	}

	/**
	 * The value of a text attribute, <code>null</code> if it is empty.
	 */
	public static String text(TLObject object, String attribute) {
		String value = (String) object.tValueByName(attribute);
		return value == null || value.isBlank() ? null : value.trim();
	}

	/**
	 * The value of a <code>tl.core:Date</code> attribute for the given day: midnight of the day in
	 * the system time zone, exactly what a date field of a form and the TL-Script function
	 * <code>date(y, m, d)</code> store. No instant is converted between time zones, so the day never
	 * shifts.
	 *
	 * @return The value, <code>null</code> for no day.
	 */
	public static Date date(LocalDate day) {
		if (day == null) {
			return null;
		}
		Calendar calendar = CalendarUtil.createCalendar();
		calendar.clear();
		calendar.set(day.getYear(), day.getMonthValue() - 1, day.getDayOfMonth(), 0, 0, 0);
		return calendar.getTime();
	}

	/**
	 * The value of a <code>tl.core:DateTime</code> attribute for the given local time as a document
	 * prints it: that time in the system time zone.
	 *
	 * @return The value, <code>null</code> for no time.
	 */
	public static Date dateTime(LocalDateTime time) {
		if (time == null) {
			return null;
		}
		Calendar calendar = CalendarUtil.createCalendar();
		calendar.clear();
		calendar.set(time.getYear(), time.getMonthValue() - 1, time.getDayOfMonth(), time.getHour(), time.getMinute(),
			time.getSecond());
		return calendar.getTime();
	}

	/**
	 * The day of a <code>tl.core:Date</code> value, the inverse of {@link #date(LocalDate)}.
	 */
	public static LocalDate day(Date date) {
		if (date == null) {
			return null;
		}
		Calendar calendar = CalendarUtil.createCalendar();
		calendar.setTime(date);
		return LocalDate.of(calendar.get(Calendar.YEAR), calendar.get(Calendar.MONTH) + 1,
			calendar.get(Calendar.DAY_OF_MONTH));
	}
}
