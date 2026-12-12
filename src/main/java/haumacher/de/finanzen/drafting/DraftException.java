/*
 * Copyright (c) 2026 haumacher.de. All Rights Reserved
 */
package haumacher.de.finanzen.drafting;

import com.top_logic.basic.util.ResKey;
import com.top_logic.util.error.TopLogicException;

/**
 * There is no draft of a parser, or it cannot be approved; the message is the reason as the user
 * reads it.
 */
public class DraftException extends TopLogicException {

	/**
	 * Creates a {@link DraftException}.
	 *
	 * @param reason
	 *        The reason in the language of the user.
	 */
	public DraftException(String reason) {
		super(ResKey.text(reason));
	}
}
