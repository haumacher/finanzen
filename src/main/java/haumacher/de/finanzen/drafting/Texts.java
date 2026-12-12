/*
 * Copyright (c) 2026 haumacher.de. All Rights Reserved
 */
package haumacher.de.finanzen.drafting;

import com.top_logic.basic.util.ResKey;
import com.top_logic.util.Resources;

/**
 * The texts of this package in the language of the session, from the bundle
 * <code>finanzen.app-messages</code>.
 */
final class Texts {

	private static final String PREFIX = "finanzen.draft.";

	private Texts() {
		// Static functions only.
	}

	static String text(String key, String fallback, Object... arguments) {
		String result =
			Resources.getInstance().getString(ResKey.fallback(ResKey.legacy(PREFIX + key), ResKey.text(fallback)));
		for (int n = 0; n < arguments.length; n++) {
			result = result.replace("{" + n + "}", String.valueOf(arguments[n]));
		}
		return result;
	}
}
