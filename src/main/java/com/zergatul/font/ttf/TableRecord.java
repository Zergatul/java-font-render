package com.zergatul.font.ttf;

/**
 * Table directory entry, exactly as stored in the font. The offset is relative to the start of the file.
 * The checksum is not verified, and the range is only checked when the table is opened.
 */
record TableRecord(String tag, long checksum, long offset, long length) {}
