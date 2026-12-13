package com.spatialworkbench.agentworkbench.platform

import android.content.Context
import android.util.Log
import com.aetherdesk.ffi.MobilePairInvite
import com.aetherdesk.sdk.AetherMultiWindowClient

/**
 * Process-scoped holder around [AetherMultiWindowClient] so every spatial `StreamSurfaceWindow`
 * shares one Ed25519 viewer identity and Rust QUIC runtime while owning its own independent
 * [AetherSpatialVideoSlot] (`MediaCodec -> TextureView Surface`).
 */
object AetherStreamBridge {
    private const val TAG = "AetherStreamBridge"
    private const val DEVICE_NAME = "Pico-Spatial-Workbench"

    private val lock = Any()
    private val spatialSlots = LinkedHashMap<String, AetherSpatialVideoSlot>()
    @Volatile
    private var clientInstance: AetherMultiWindowClient? = null
    @Volatile
    private var initError: String? = null

    fun client(context: Context): AetherMultiWindowClient? {
        clientInstance?.let { return it }
        synchronized(lock) {
            clientInstance?.let { return it }
            return runCatching {
                AetherMultiWindowClient(context.applicationContext, DEVICE_NAME).also { created ->
                    clientInstance = created
                    initError = null
                    Log.i(TAG, "AETHER_VIEWER_ENDPOINT_ID=${created.localEndpointId}")
                    Log.i(TAG, "AETHER_VIEWER_SHORT_ID=${created.shortLocalId} sdk=${created.sdkVersion()}")
                }
            }.onFailure { err ->
                initError = err.message ?: err.javaClass.simpleName
                Log.e(TAG, "Failed to initialize AetherMultiWindowClient: $initError", err)
            }.getOrNull()
        }
    }

    fun lastInitError(): String? = initError

    fun slotFor(context: Context, slotId: String): AetherSpatialVideoSlot? {
        val c = client(context) ?: return null
        val key = slotId.trim()
        synchronized(lock) {
            return spatialSlots.getOrPut(key) {
                AetherSpatialVideoSlot(slotId = key, core = c.core)
            }
        }
    }

    fun parseInvite(context: Context, rawUri: String): MobilePairInvite? =
        runCatching { client(context)?.parseInviteUri(rawUri) }.getOrNull()

    fun releaseSlot(slotId: String) {
        val removed = synchronized(lock) { spatialSlots.remove(slotId.trim()) }
        removed?.release()
    }
}
