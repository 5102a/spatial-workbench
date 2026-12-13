package com.spatialworkbench.agentworkbench.spatialkit

import android.util.Log
import com.pico.spatial.core.ecs.Entity
import com.pico.spatial.core.ecs.ImageBasedLightSource
import com.pico.spatial.core.ecs.LoadType
import com.pico.spatial.core.ecs.ModelComponent
import com.pico.spatial.core.ecs.ModelEntity
import com.pico.spatial.core.ecs.StageEnvironmentLightingComponent
import com.pico.spatial.core.ecs.TransformComponent
import com.pico.spatial.core.ecs.resource.ImageBasedLightingGenerationOption
import com.pico.spatial.core.ecs.resource.ImageBasedLightingSampleQuality
import com.pico.spatial.core.ecs.resource.MaterialCullingMode
import com.pico.spatial.core.ecs.resource.MeshResource
import com.pico.spatial.core.ecs.resource.TextureResource
import com.pico.spatial.core.ecs.resource.UnlitMaterial
import com.pico.spatial.core.math.EulerAngles
import com.pico.spatial.core.math.Vector3

private data class PanoramaTextureBundle(
    val skyTextures: List<TextureResource>,
    val skyMaterials: List<UnlitMaterial>,
    val iblTexture: TextureResource?,
) {
    fun close() {
        skyMaterials.forEach { runCatching { it.close() } }
        skyTextures.forEach { runCatching { it.close() } }
        iblTexture?.let { runCatching { it.close() } }
    }
}

/**
 * L2 Data-Driven Universal 3D Scene Runtime for PICO OS 6 Spatial SDK.
 * Renders custom user-imported 360° equirectangular panoramas on a single-pass SkyDome
 * with fast IBL lighting, or hides the dome cleanly for PICO OS 6 MR Passthrough.
 */
class SpatialSceneRuntime {
    companion object {
        private const val TAG = "SpatialScene"
    }

    var nodeMesh: MeshResource? = null
        private set
    var beaconMesh: MeshResource? = null
        private set
    private var skySphereMesh: MeshResource? = null

    private val statusMaterials = mutableMapOf<SpatialVisualState, UnlitMaterial>()
    private var activePanoramaPackId: String? = null
    private var activePanoramaBundle: PanoramaTextureBundle? = null
    private var appliedPackKey: String? = null

    val agentEntities = mutableMapOf<String, Entity>()

    var skySphereEntity: Entity? = null
    private var skyFallbackEntity: Entity? = null
    var totemEntity: Entity? = null
    var leftBeacon: Entity? = null
    var rightBeacon: Entity? = null
    var topBannerEntity: Entity? = null
    var leftWingEntity: Entity? = null
    var rightWingEntity: Entity? = null

    fun ensureBaseResources() {
        if (nodeMesh == null) {
            nodeMesh = SpatialEntityFactory.createBoxMesh(Vector3(0.09f, 0.09f, 0.09f), "agent_node_cube")
                .also { it.toGlobal() }
        }
        if (beaconMesh == null) {
            beaconMesh = SpatialEntityFactory.createBoxMesh(Vector3(0.10f, 0.10f, 0.10f), "studio_health_beacon")
                .also { it.toGlobal() }
        }
        if (skySphereMesh == null) {
            skySphereMesh = SpatialEntityFactory.createEquirectangularSkyDomeMesh(
                radius = 60.0f,
                lonSegments = 72,
                latSegments = 36,
            ).also { it.toGlobal() }
        }
        SpatialVisualState.entries.forEach { visualState ->
            if (visualState !in statusMaterials) {
                statusMaterials[visualState] = SpatialEntityFactory
                    .createUnlitMaterial(SpatialScenePalette.colorFor(visualState))
                    .also { it.toGlobal() }
            }
        }
    }

    fun createSkySphere(initialPack: EnvironmentPackSpec, theaterDimActive: Boolean): Entity {
        val fallbackMat = statusMaterial(SpatialVisualState.IDLE)
        val root = Entity().apply {
            setName("panorama_360_skydome_root")
            components[TransformComponent::class.java]?.apply {
                setPosition(Vector3(0f, 1.45f, 0f))
                setEulerAngles(EulerAngles(0f, 0f, 0f))
            }
        }
        val fallbackEntity = ModelEntity(skySphereMesh!!, fallbackMat).apply {
            setName("panorama_fallback_sphere")
            components[ModelComponent::class.java]?.isVisible = false
        }
        root.addChild(fallbackEntity)

        skySphereEntity = root
        skyFallbackEntity = fallbackEntity
        if (initialPack.sourceType == EnvironmentPackSourceType.PASSTHROUGH || initialPack.panoramaPath.isBlank()) {
            root.components[TransformComponent::class.java]?.scaleVector = Vector3(0f, 0f, 0f)
        }
        applyEnvironmentPack(initialPack, theaterDimActive)
        return root
    }

    fun isPanoramaCached(packId: String): Boolean = activePanoramaPackId == packId && activePanoramaBundle != null

    fun applyEnvironmentPack(pack: EnvironmentPackSpec, theaterDimActive: Boolean) {
        val root = skySphereEntity ?: return
        val key = "${pack.id}|dim=$theaterDimActive"
        if (appliedPackKey == key) return
        appliedPackKey = key

        if (pack.sourceType == EnvironmentPackSourceType.PASSTHROUGH || pack.panoramaPath.isBlank()) {
            skyFallbackEntity?.components?.get(ModelComponent::class.java)?.isVisible = false
            root.components[TransformComponent::class.java]?.scaleVector = Vector3(0f, 0f, 0f)
            root.components[StageEnvironmentLightingComponent::class.java] =
                StageEnvironmentLightingComponent(ImageBasedLightSource.None, 0f)
            releaseActivePanorama(root)
            return
        }

        val bundle = loadOrGetPanorama(pack, root)
            ?: loadOrGetPanorama(EnvironmentPackRegistry.defaultVirtualPack(), root)
            ?: run {
                skyFallbackEntity?.components?.get(ModelComponent::class.java)?.isVisible = false
                root.components[TransformComponent::class.java]?.scaleVector = Vector3(0f, 0f, 0f)
                return
            }

        root.components[TransformComponent::class.java]?.scaleVector = Vector3(1f, 1f, 1f)
        skyFallbackEntity?.let { fb ->
            SpatialEntityFactory.applyMaterial(fb, bundle.skyMaterials.first(), visible = true)
        }
        Log.i(TAG, "Applied single-pass SkyDome (${pack.id})")
        val iblSource = bundle.iblTexture?.let { ImageBasedLightSource.Single(it) }
            ?: ImageBasedLightSource.None
        val intensity = if (theaterDimActive) pack.theaterDimIblIntensity else pack.iblIntensity
        root.components[StageEnvironmentLightingComponent::class.java] =
            StageEnvironmentLightingComponent(iblSource, intensity)
    }

    private fun releaseActivePanorama(root: Entity?) {
        val prev = activePanoramaBundle ?: return
        activePanoramaBundle = null
        activePanoramaPackId = null
        val fallback = statusMaterials[SpatialVisualState.IDLE]
        if (fallback != null) {
            skyFallbackEntity?.let { SpatialEntityFactory.applyMaterial(it, fallback, visible = false) }
        }
        root?.components?.set(
            StageEnvironmentLightingComponent::class.java,
            StageEnvironmentLightingComponent(ImageBasedLightSource.None, 0f),
        )
        prev.close()
    }

    private fun loadOrGetPanorama(pack: EnvironmentPackSpec, root: Entity?): PanoramaTextureBundle? {
        if (activePanoramaPackId == pack.id) {
            activePanoramaBundle?.let { return it }
        }
        val loadType = when (pack.sourceType) {
            EnvironmentPackSourceType.FILE_PANORAMA -> LoadType.FROM_STORAGE
            EnvironmentPackSourceType.ASSET_PANORAMA -> LoadType.FROM_ASSETS
            EnvironmentPackSourceType.PASSTHROUGH -> return null
        }
        releaseActivePanorama(root)

        val iblTex = runCatching {
            val iblOpt = ImageBasedLightingGenerationOption().apply {
                sampleQuality = ImageBasedLightingSampleQuality.FAST
                desiredCubemapFaceSize = 64L
            }
            val iblPath = if (loadType == LoadType.FROM_ASSETS && pack.panoramaPath.endsWith(".jpg")) {
                pack.panoramaPath.removeSuffix(".jpg") + "_ibl.jpg"
            } else {
                pack.panoramaPath
            }
            runCatching {
                TextureResource.load(path = iblPath, loadType = loadType, option = iblOpt)
            }.getOrElse {
                TextureResource.load(path = pack.panoramaPath, loadType = loadType, option = iblOpt)
            }.also { it.toGlobal() }
        }.getOrNull()

        return runCatching {
            val skyTex = TextureResource.load(path = pack.panoramaPath, loadType = loadType)
                .also { it.toGlobal() }
            val skyMat = UnlitMaterial.create().apply {
                setBaseColorTexture(skyTex)
                setCullingMode(MaterialCullingMode.BACK)
                setApplyToneMapping(false)
            }.also { it.toGlobal() }
            PanoramaTextureBundle(
                skyTextures = listOf(skyTex),
                skyMaterials = listOf(skyMat),
                iblTexture = iblTex,
            ).also {
                activePanoramaPackId = pack.id
                activePanoramaBundle = it
            }
        }.onFailure {
            iblTex?.let { runCatching { it.close() } }
        }.getOrNull()
    }

    fun statusMaterial(visualState: SpatialVisualState): UnlitMaterial = statusMaterials.getValue(visualState)

    fun close() {
        agentEntities.clear()
        skyFallbackEntity = null
        skySphereEntity = null
        totemEntity = null
        leftBeacon = null
        rightBeacon = null
        topBannerEntity = null
        leftWingEntity = null
        rightWingEntity = null
        appliedPackKey = null
        releaseActivePanorama(null)
        nodeMesh?.close()
        nodeMesh = null
        beaconMesh?.close()
        beaconMesh = null
        skySphereMesh?.close()
        skySphereMesh = null
        statusMaterials.values.forEach { it.close() }
        statusMaterials.clear()
    }
}
