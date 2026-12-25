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
    private var lockouts = 0
    private var lockedUntil = 0L

    /** Wrong PINs since the last [unlock], to show on this phone. */
    var wrongPins = 0
        private set

    var pin: String = newPin()
        private set

    @Synchronized
    fun pair(pinTyped: String, name: String): PairResult {
        val now = clock()
        if (now < lockedUntil) return PairResult.Locked(((lockedUntil - now + 999) / 1000).toInt())
        if (!same(pinTyped.trim().toByteArray(), pin.toByteArray())) {
            failures++
            wrongPins++
            if (failures >= MAX_FAILURES) {
                failures = 0
                // Keep guessing pointless: a new PIN and a longer break every time.
                val lock = (LOCK_MS shl lockouts.coerceAtMost(6)).coerceAtMost(MAX_LOCK_MS)
                lockouts++
                lockedUntil = now + lock
                pin = newPin()
                return PairResult.Locked((lock / 1000).toInt())
            }
            return PairResult.WrongPin
        }
        failures = 0
        lockouts = 0
        prune(now)
        if (guests.size >= MAX_GUESTS) return PairResult.Full
        val token = ByteArray(24).also(random::nextBytes).joinToString("") { "%02x".format(it) }
        val clean = name.filter { !it.isISOControl() }.trim().take(MAX_NAME).ifEmpty { tr("Guest {0}", nextId) }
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

    /** Sends someone away. They know the PIN, so there is a new one; the others stay. */
    @Synchronized
    fun remove(id: Int) {
        if (guests.removeAll { it.id == id }) pin = newPin()
    }

    /** How long nobody can join because of wrong PINs; 0 = they can. */
    @Synchronized
    fun lockedMs(): Long = (lockedUntil - clock()).coerceAtLeast(0)

    /** The person at the phone lets people try again now, with a new PIN. */
    @Synchronized
    fun unlock() {
        failures = 0
        lockouts = 0
        wrongPins = 0
        lockedUntil = 0
        pin = newPin()
    }

    /** Sends everyone away and changes the PIN. */
    @Synchronized
    fun reset() {
        guests.clear()
        unlock()
    }

    private fun prune(now: Long) = guests.removeAll { now - it.lastSeenMs > FORGET_MS }

    private fun newPin() = "%06d".format(random.nextInt(1_000_000))

    private fun same(a: ByteArray, b: ByteArray) = MessageDigest.isEqual(a, b)

    companion object {
        const val MAX_GUESTS = 5
        const val MAX_FAILURES = 5
        const val LOCK_MS = 60_000L
        const val MAX_LOCK_MS = 3_600_000L
        const val ONLINE_MS = 6_000L
        private const val FORGET_MS = 30 * 60_000L
        private const val MAX_NAME = 24
    }
}
