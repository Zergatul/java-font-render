package com.zergatul.font.ttf;

/**
 * The data of a {@code CFF2} table that the charstrings of some glyphs depend on. A font has at least one of these.
 *
 * @param privateDict all values of the Private DICT, after blending those that vary. Most of them are for hints. Unlike
 *                    everything else here, they depend on the instance.
 * @param vsindex     list of variation regions for charstrings that do not select another one. It does not have to
 *                    exist, unless a charstring uses it.
 */
record Cff2FontDict(CffDict privateDict, int vsindex, CffSubrs localSubrs) {}
