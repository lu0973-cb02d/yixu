@file:Suppress("PackageDirectoryMismatch")
package org.junit

import kotlin.math.abs
import kotlin.test.assertTrue as holds

// Enough of JUnit for the Android app's own tests, which run on the iPhone compiler too (see build.gradle.kts).

typealias Test = kotlin.test.Test

object Assert {
    fun assertEquals(expected: Any?, actual: Any?) = kotlin.test.assertEquals(expected, actual)
    fun assertEquals(expected: Long, actual: Long) = kotlin.test.assertEquals(expected, actual)
    fun assertEquals(message: String, expected: Any?, actual: Any?) = kotlin.test.assertEquals(expected, actual, message)
    fun assertEquals(expected: Float, actual: Float, delta: Float) = holds(abs(expected - actual) <= delta, "expected $expected, was $actual")
    fun assertEquals(message: String, expected: Float, actual: Float, delta: Float) = holds(abs(expected - actual) <= delta, "$message: expected $expected, was $actual")
    fun assertEquals(expected: Double, actual: Double, delta: Double) = holds(abs(expected - actual) <= delta, "expected $expected, was $actual")
    fun assertNotEquals(unexpected: Any?, actual: Any?) = kotlin.test.assertNotEquals(unexpected, actual)
    fun assertTrue(condition: Boolean) = holds(condition)
    fun assertTrue(message: String, condition: Boolean) = holds(condition, message)
    fun assertFalse(condition: Boolean) = holds(!condition)
    fun assertFalse(message: String, condition: Boolean) = holds(!condition, message)
    fun assertSame(expected: Any?, actual: Any?) { kotlin.test.assertSame(expected, actual) }
    fun assertNull(value: Any?) { kotlin.test.assertNull(value) }
    fun assertNull(message: String, value: Any?) { kotlin.test.assertNull(value, message) }
    fun assertNotNull(value: Any?) { kotlin.test.assertNotNull(value) }
    fun assertNotNull(message: String, value: Any?) { kotlin.test.assertNotNull(value, message) }
}
