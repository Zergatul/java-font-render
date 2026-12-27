package com.zergatul.font.ttf;

/**
 * Decoded string from the naming table.
 *
 * @param languageId  platform-specific language, or a reference to a language tag if {@code languageTag} is present
 * @param languageTag BCP 47 tag stored in the font, or null if the language is identified only by its ID
 */
record NameRecord(int platformId, int encodingId, int languageId, int nameId, String languageTag, String value) {}
