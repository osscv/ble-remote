package com.osscv.bleremote.core

import java.security.MessageDigest
import java.security.SecureRandom

/** Someone who joined from another phone on the same Wi-Fi. */
data class LanGuest(val id: Int, val name: String, val lastSeenMs: Long)

/**
 * Who may control this phone over Wi-Fi. Joining needs the 6-digit PIN shown on this
 * phone; each guest then holds a random token. Guessing is slowed down and the PIN
 * changes after repeated failures. Thread-safe.
 */
class LanAccess(private val random: SecureRandom = SecureRandom(), private val clock: () -> Long) {

    sealed interface PairResult {
        data class Ok(val token: String) : PairResult
        data object WrongPin : PairResult
        /** Too many wrong PINs; try again after [seconds]. */
        data class Locked(val seconds: Int) : PairResult
        data object Full : PairResult
    }

    private class Entry(val id: Int, val name: String, val token: ByteArray, var lastSeenMs: Long)

    private val guests = mutableListOf<Entry>()
    private var nextId = 1
    private var failures = 0
    private var totalFailures = 0
    private var lockedUntil = 0L

    var pin: String = newPin()
        private set

    @Synchronized
    fun pair(pinTyped: String, name: String): PairResult {
        val now = clock()
        if (now < lockedUntil) return PairResult.Locked(((lockedUntil - now + 999) / 1000).toInt())
        if (!same(pinTyped.trim().toByteArray(), pin.toByteArray())) {
            failures++
            totalFailures++
            if (failures >= MAX_FAILURES) {
                failures = 0
                lockedUntil = now + LOCK_MS
                // Keep guessing pointless: a new PIN after every lock-out.
                pin = newPin()
                return PairResult.Locked((LOCK_MS / 1000).toInt())
            }
            return PairResult.WrongPin
        }
        failures = 0
        prune(now)
        if (guests.size >= MAX_GUESTS) return PairResult.Full
        val token = ByteArray(24).also(random::nextBytes).joinToString("") { "%02x".format(it) }
        val clean = name.filter { !it.isISOControl() }.trim().take(MAX_NAME).ifEmpty { "Guest $nextId" }
        guests += Entry(nextId++, clean, token.toByteArray(), now)
        return PairResult.Ok(token)
    }

    /** The guest holding [token], or null. */
    @Synchronized
    fun guest(token: String?): LanGuest? {
        if (token.isNullOrEmpty() || token.length > 100) return null
        val bytes = token.toByteArray()
        val entry = guests.firstOrNull { same(it.token, bytes) } ?: return null
        entry.lastSeenMs = clock()
        return LanGuest(entry.id, entry.name, entry.lastSeenMs)
    }

    /** Guests seen in the last few seconds are connected; others may come back. */
    @Synchronized
    fun guests(): List<LanGuest> = guests.map { LanGuest(it.id, it.name, it.lastSeenMs) }

    @Synchronized
    fun remove(id: Int) {
        guests.removeAll { it.id == id }
    }

    /** Sends everyone away and changes the PIN. */
    @Synchronized
    fun reset() {
        guests.clear()
        failures = 0
        pin = newPin()
    }

    private fun prune(now: Long) = guests.removeAll { now - it.lastSeenMs > FORGET_MS }

    private fun newPin() = "%06d".format(random.nextInt(1_000_000))

    private fun same(a: ByteArray, b: ByteArray) = MessageDigest.isEqual(a, b)

    companion object {
        const val MAX_GUESTS = 5
        const val MAX_FAILURES = 5
        const val LOCK_MS = 60_000L
        const val ONLINE_MS = 6_000L
        private const val FORGET_MS = 30 * 60_000L
        private const val MAX_NAME = 24
    }
}
