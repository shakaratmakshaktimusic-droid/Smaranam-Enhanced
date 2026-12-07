package com.example.blocker

import java.util.concurrent.atomic.AtomicBoolean

/**
 * A non-resetting coalescing gate for enforcement rechecks.
 *
 * The first retry schedules one scan. Further retries while that scan is pending are coalesced
 * instead of moving the deadline forward indefinitely. The gate is cleared immediately before
 * the scan starts, so a new event during the scan can request one trailing pass.
 */
internal class ProtectionRecheckGate {
    private val pending = AtomicBoolean(false)

    fun request(): Boolean = pending.compareAndSet(false, true)

    fun beginRun() {
        pending.set(false)
    }

    fun cancel() {
        pending.set(false)
    }

    fun isPending(): Boolean = pending.get()
}
