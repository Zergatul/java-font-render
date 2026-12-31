package com.zergatul.font.ttf;

/**
 * Letters that are shown as small capitals, which look like capital letters at about the height of lowercase ones. See
 * {@link TextOptions#withSmallCaps}.
 */
public enum SmallCaps {

    /** No small capitals. */
    NONE(false, false),

    /** Small capitals in place of lowercase letters ({@code smcp}), while capital letters keep their size. */
    LOWERCASE(true, false),

    /** Small capitals in place of capital letters ({@code c2sc}), for example for abbreviations. */
    UPPERCASE(false, true),

    /** Small capitals in place of all letters. */
    ALL(true, true);

    final boolean lowercase;
    final boolean uppercase;

    SmallCaps(boolean lowercase, boolean uppercase) {
        this.lowercase = lowercase;
        this.uppercase = uppercase;
    }
}
