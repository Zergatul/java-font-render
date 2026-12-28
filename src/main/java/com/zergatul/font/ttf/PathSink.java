package com.zergatul.font.ttf;

/**
 * Receives closed paths made of straight lines, quadratic and cubic curves in any combination, which is enough for
 * every {@link Outline}.
 */
interface PathSink extends QuadraticPathSink, CubicPathSink {}
