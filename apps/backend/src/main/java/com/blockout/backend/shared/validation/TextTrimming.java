package com.blockout.backend.shared.validation;

import java.util.function.IntPredicate;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;

/** Outer-whitespace normalization for API text fields and JavaScript form values. */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
public final class TextTrimming {
  /**
   * Removes ECMAScript whitespace and line terminators without changing interior text.
   *
   * @param value supplied text, or null for an omitted field
   * @return normalized text with omission preserved
   */
  public static String trim(String value) {
    return trim(value, TextTrimming::isWhitespace);
  }

  /**
   * Also removes the separators recognized by {@link String#strip()} for fields that already accept
   * Java whitespace. A single scan handles interleaved separators and nonbreaking spaces.
   */
  public static String trimIncludingJavaWhitespace(String value) {
    return trim(value, character -> isWhitespace(character) || Character.isWhitespace(character));
  }

  private static String trim(String value, IntPredicate whitespace) {
    if (value == null) {
      return null;
    }
    int start = 0;
    int end = value.length();
    while (start < end && whitespace.test(value.charAt(start))) {
      start++;
    }
    while (end > start && whitespace.test(value.charAt(end - 1))) {
      end--;
    }
    return value.substring(start, end);
  }

  /**
   * Recognizes the ECMAScript trim set, including nonbreaking space and BOM.
   *
   * @param character current outer UTF-16 character
   * @return whether ordinary JavaScript trim removes it
   */
  private static boolean isWhitespace(int character) {
    return Character.isSpaceChar(character)
        || (character >= '\t' && character <= '\r')
        || character == '\ufeff';
  }
}
