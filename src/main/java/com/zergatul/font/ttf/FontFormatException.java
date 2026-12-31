package com.zergatul.font.ttf;

import java.io.IOException;

/**
 * Thrown when font data is malformed, truncated or uses an unsupported format.
 */
public class FontFormatException extends IOException {

    FontFormatException(String message) {
        super(message);
    }
}
