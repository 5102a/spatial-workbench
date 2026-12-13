package com.spatialworkbench.agentworkbench.spatialkit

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
    val skyTexture: TextureResource,
    val skyMaterial: UnlitMaterial,
    val iblTexture: TextureResource?,
) {
    fun close() {
        skyMaterial.close()
        skyTexture.close()
        iblTexture?.close()
    }
}

/**
 * L2 Data-Driven Universal 3D Scene Runtime for PICO OS 6 Spatial SDK.
 * Decouples 360° SkySphere + IBL + Theater Dimming + OpenUSD (.usdz) foreground prop slots
 * from business UI windows so switching environments/themes/layouts requires zero rendering rewrites.
 */
class SpatialSceneRuntime {
    var nodeMesh: MeshResource? = null
        private set
    var beaconMesh: MeshResource? = null
        private set
    private var skySphereMesh: MeshResource? = null

    private val statusMaterials = mutableMapOf<SpatialVisualState, UnlitMaterial>()
    private val panoramaCache = mutableMapOf<String, PanoramaTextureBundle>()
    private var appliedPackKey: String? = null

    val agentEntities = mutableMapOf<String, Entity>()
    val foregroundPropEntities = mutableMapOf<String, Entity>()

    var skySphereEntity: Entity? = null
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
            skySphereMesh = MeshResource.createSphere(18.0f).also { it.toGlobal() }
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
        val sphere = ModelEntity(skySphereMesh!!, fallbackMat).apply {
            setName("panorama_360_skysphere")
            components[TransformComponent::class.java]?.apply {
                setPosition(Vector3(0f, 1.4f, 0f))
                // MeshResource.createSphere places south pole along +Z; +90° X puts north zenith +Y
                // so every equirectangular 360° panorama renders with a level horizon.
                setEulerAngles(EulerAngles(90f, 0f, 0f))
            }
        }
        skySphereEntity = sphere
        applyEnvironmentPack(initialPack, theaterDimActive)
        return sphere
    }

    /**
     * Preloads all unique OpenUSD (.usdz) foreground prop assets declared by built-in Scene Packs
     * so switching between Schemes A / B / C / D hot-swaps 3D stage geometry with zero hitching.
     */
    suspend fun preloadForegroundProps(
        packs: List<EnvironmentPackSpec>,
        initialPlacement: SpatialVec3,
        addToScene: (Entity) -> Unit,
    ) {
        val uniqueAssets = packs
            .map { it.foregroundPropAsset.trim() }
            .filter { it.isNotEmpty() }
            .distinct()
        for (assetPath in uniqueAssets) {
            if (assetPath in foregroundPropEntities) continue
            val loaded = runCatching {
                Entity.loadSuspend(uriString = "asset://$assetPath")
            }.getOrNull() ?: continue
            loaded.setName("scene_prop_${assetPath.substringAfterLast('/').substringBeforeLast('.')}")
            loaded.components[TransformComponent::class.java]?.apply {
                setPosition(Vector3(initialPlacement.x, initialPlacement.y, initialPlacement.z))
                scaleVector = Vector3(0.0001f, 0.0001f, 0.0001f)
            }
            foregroundPropEntities[assetPath] = loaded
            addToScene(loaded)
        }
    }

    fun applyEnvironmentPack(pack: EnvironmentPackSpec, theaterDimActive: Boolean) {
        val sphere = skySphereEntity ?: return
        val key = "${pack.id}|dim=$theaterDimActive"
        if (appliedPackKey == key) return
        appliedPackKey = key

        if (pack.sourceType == EnvironmentPackSourceType.PASSTHROUGH || pack.panoramaPath.isBlank()) {
            sphere.components[ModelComponent::class.java]?.isVisible = false
            sphere.components[StageEnvironmentLightingComponent::class.java] =
                StageEnvironmentLightingComponent(ImageBasedLightSource.None, 0f)
            return
        }

        val bundle = loadOrGetPanorama(pack)
            ?: loadOrGetPanorama(EnvironmentPackRegistry.defaultVirtualPack())
            ?: return

        SpatialEntityFactory.applyMaterial(sphere, bundle.skyMaterial, visible = true)
        val iblSource = bundle.iblTexture?.let { ImageBasedLightSource.Single(it) }
            ?: ImageBasedLightSource.None
        val intensity = if (theaterDimActive) pack.theaterDimIblIntensity else pack.iblIntensity
        sphere.components[StageEnvironmentLightingComponent::class.java] =
            StageEnvironmentLightingComponent(iblSource, intensity)
    }

    fun syncForegroundProps(
        activePack: EnvironmentPackSpec,
        placement: SpatialVec3,
    ) {
        val activeAsset = activePack.foregroundPropAsset.trim()
        val activeScale = activePack.foregroundPropScale.coerceIn(0.15f, 1.8f)
        foregroundPropEntities.forEach { (assetPath, entity) ->
            val isSelected = assetPath == activeAsset
            entity.components[TransformComponent::class.java]?.apply {
                setPosition(Vector3(placement.x, placement.y, placement.z))
                scaleVector = if (isSelected) {
                    Vector3(activeScale, activeScale, activeScale)
                } else {
                    Vector3(0.0001f, 0.0001f, 0.0001f)
                }
            }
        }
    }

    private fun loadOrGetPanorama(pack: EnvironmentPackSpec): PanoramaTextureBundle? {
        panoramaCache[pack.id]?.let { return it }
        val loadType = when (pack.sourceType) {
            EnvironmentPackSourceType.FILE_PANORAMA -> LoadType.FROM_STORAGE
            EnvironmentPackSourceType.ASSET_PANORAMA -> LoadType.FROM_ASSETS
            EnvironmentPackSourceType.PASSTHROUGH -> return null
        }
        return runCatching {
            val skyTex = TextureResource.load(path = pack.panoramaPath, loadType = loadType)
                .also { it.toGlobal() }
            val skyMat = UnlitMaterial.create().apply {
                setBaseColorTexture(skyTex)
                setCullingMode(MaterialCullingMode.FRONT)
                setApplyToneMapping(false)
            }.also { it.toGlobal() }
            val iblTex = runCatching {
                val iblOpt = ImageBasedLightingGenerationOption().apply {
                    sampleQuality = ImageBasedLightingSampleQuality.FAST
                    desiredCubemapFaceSize = 64L
                }
                TextureResource.load(path = pack.panoramaPath, loadType = loadType, option = iblOpt)
                    .also { it.toGlobal() }
            }.getOrNull()
            PanoramaTextureBundle(skyTex, skyMat, iblTex).also { panoramaCache[pack.id] = it }
        }.getOrNull()
    }

    fun statusMaterial(visualState: SpatialVisualState): UnlitMaterial = statusMaterials.getValue(visualState)

    fun close() {
        agentEntities.clear()
        foregroundPropEntities.clear()
        skySphereEntity = null
        totemEntity = null
        leftBeacon = null
        rightBeacon = null
        topBannerEntity = null
        leftWingEntity = null
        rightWingEntity = null
        appliedPackKey = null
        panoramaCache.values.forEach { it.close() }
        panoramaCache.clear()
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
