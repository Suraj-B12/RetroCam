package com.example.x

import android.util.Log
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * SyncCoordinator - Single source of truth for all cache operations.
 * 
 * Ensures:
 * - No concurrent Room writes (via Mutex)
 * - Single sync operation at a time
 * - All components use same coordination layer
 * 
 * Used by: PostRepository, LikeCheckWorker, LikeNotificationManager
 */
object SyncCoordinator {
    
    private const val TAG = "SyncCoordinator"
    
    // Mutex for serializing all cache write operations
    private val writeMutex = Mutex()
    
    // Mutex for serializing network sync operations
    private val syncMutex = Mutex()
    
    // Current sync state
    sealed class SyncState {
        object Idle : SyncState()
        object Syncing : SyncState()
        data class Error(val message: String) : SyncState()
    }
    
    private val _syncState = MutableStateFlow<SyncState>(SyncState.Idle)
    val syncState: StateFlow<SyncState> = _syncState.asStateFlow()
    
    // Track last sync time for debouncing
    @Volatile
    private var lastSyncTimeMs: Long = 0
    private const val MIN_SYNC_INTERVAL_MS = 5000L // 5 seconds debounce
    
    // Cache version for coordinated invalidation across components
    @Volatile
    var cacheVersion: Long = 0L
        private set
    
    /**
     * Increment cache version (call when caches are cleared).
     */
    fun incrementCacheVersion() {
        cacheVersion++
        Log.d(TAG, "Cache version incremented to $cacheVersion")
    }
    
    /**
     * Get last sync timestamp (for staleness checks).
     */
    fun getLastSyncTime(): Long = lastSyncTimeMs
    
    /**
     * Execute a cache write operation with mutex protection.
     * Guarantees no concurrent writes to Room.
     */
    suspend fun <T> withCacheWrite(operation: String, block: suspend () -> T): T {
        return writeMutex.withLock {
            Log.d(TAG, "Cache write: $operation")
            block()
        }
    }
    
    /**
     * Execute a network sync operation with mutex protection.
     * Guarantees only one sync at a time.
     * Returns false if sync was skipped (debounced or already running).
     */
    suspend fun <T> withNetworkSync(
        operation: String,
        force: Boolean = false,
        block: suspend () -> T
    ): Pair<Boolean, T?> {
        // Check debounce (unless forced)
        if (!force) {
            val timeSinceLastSync = System.currentTimeMillis() - lastSyncTimeMs
            if (timeSinceLastSync < MIN_SYNC_INTERVAL_MS) {
                Log.d(TAG, "Sync debounced: $operation (${timeSinceLastSync}ms since last)")
                @Suppress("UNCHECKED_CAST")
                return Pair(false, null as T?)
            }
        }
        
        // Try to acquire sync lock
        if (!syncMutex.tryLock()) {
            Log.d(TAG, "Sync skipped (already in progress): $operation")
            @Suppress("UNCHECKED_CAST")
            return Pair(false, null as T?)
        }
        
        return try {
            _syncState.value = SyncState.Syncing
            Log.d(TAG, "Sync started: $operation")
            
            val result = block()
            
            lastSyncTimeMs = System.currentTimeMillis()
            _syncState.value = SyncState.Idle
            Log.d(TAG, "Sync completed: $operation")
            
            Pair(true, result)
        } catch (e: Exception) {
            _syncState.value = SyncState.Error(e.message ?: "Unknown error")
            Log.e(TAG, "Sync failed: $operation - ${e.message}")
            @Suppress("UNCHECKED_CAST")
            Pair(false, null as T?)
        } finally {
            syncMutex.unlock()
        }
    }
    
    /**
     * Check if sync is currently in progress.
     */
    fun isSyncing(): Boolean = syncMutex.isLocked
    
    /**
     * Force reset sync state (for error recovery).
     */
    fun resetState() {
        _syncState.value = SyncState.Idle
    }
}
