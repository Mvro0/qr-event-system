package com.qrevent.server.db;

import java.util.concurrent.locks.ReentrantLock;

/**
 * In-process fair write lock serializing registration transactions.
 *
 * <p>The SQLite {@code BEGIN IMMEDIATE} transaction remains the authoritative
 * database-level guarantee. This lock avoids unnecessary lock contention
 * between server worker threads and keeps last-seat/same-email races ordered
 * deterministically within the single Java server process.</p>
 */
public final class RegistrationWriteLock {

    private final ReentrantLock lock = new ReentrantLock(true);

    public void lock() {
        lock.lock();
    }

    public void unlock() {
        if (lock.isHeldByCurrentThread()) {
            lock.unlock();
        }
    }

    public boolean isHeldByCurrentThread() {
        return lock.isHeldByCurrentThread();
    }

    public boolean isLocked() {
        return lock.isLocked();
    }
}
