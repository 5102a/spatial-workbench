package com.spatialworkbench.agentworkbench.spatialkit

import com.pico.spatial.core.ecs.BoundingBox
import com.pico.spatial.core.ecs.CollisionComponent
import com.pico.spatial.core.ecs.Entity
import com.pico.spatial.core.ecs.HoverEffectComponent
import com.pico.spatial.core.ecs.InteractableComponent
import com.pico.spatial.core.ecs.ModelComponent
import com.pico.spatial.core.ecs.ModelEntity
import com.pico.spatial.core.ecs.TransformComponent
import com.pico.spatial.core.ecs.resource.MeshModel
import com.pico.spatial.core.ecs.resource.MeshResource
import com.pico.spatial.core.ecs.resource.PhysicsMaterialResource
import com.pico.spatial.core.ecs.resource.ShapeResource
import com.pico.spatial.core.ecs.resource.UnlitMaterial
import com.pico.spatial.core.math.Color4
import com.pico.spatial.core.math.EulerAngles
import com.pico.spatial.core.math.Vector3
import kotlin.math.max
import kotlin.math.min

/**
 * Reusable PICO Spatial SDK 6.3 3D entity, collider/interaction, and themed backdrop builder kit.
 */
object SpatialEntityFactory {
    fun createBoxMesh(size: Vector3, name: String): MeshResource {
        val hx = size.x * 0.5f
        val hy = size.y * 0.5f
        val hz = size.z * 0.5f
        val positions = listOf(
            Vector3(-hx, -hy, -hz),
            Vector3(hx, -hy, -hz),
            Vector3(hx, -hy, hz),
            Vector3(-hx, -hy, hz),
            Vector3(-hx, hy, -hz),
            Vector3(hx, hy, -hz),
            Vector3(hx, hy, hz),
            Vector3(-hx, hy, hz),
        )
        val indices = listOf(
            0, 2, 1, 0, 3, 2,
            4, 5, 6, 4, 6, 7,
            3, 6, 2, 3, 7, 6,
            0, 1, 5, 0, 5, 4,
            0, 4, 7, 0, 7, 3,
            1, 2, 6, 1, 6, 5,
        )
        val model = MeshModel(positions = positions, triangleIndices = indices)
        return MeshResource.createWithMeshModel(
            model = model,
            bounds = computeBounds(positions),
            name = name,
        )
    }

    fun createUnlitMaterial(color: SpatialColorRgba): UnlitMaterial {
        return UnlitMaterial.create().apply {
            setBaseColor(Color4(color.r, color.g, color.b, color.a))
        }
    }

    fun attachInteractiveBox(entity: Entity, colliderSize: Vector3) {
        entity.components.set(
            CollisionComponent(
                collisionShape = listOf(ShapeResource.createBox(colliderSize)),
                physicsMaterial = PhysicsMaterialResource(),
            ),
        )
        entity.components.set(InteractableComponent())
        entity.components.set(HoverEffectComponent())
    }

    fun createStatefulCubeEntity(
        spec: SpatialObjectSpec,
        mesh: MeshResource,
        material: UnlitMaterial,
    ): ModelEntity {
        val sizeVec = Vector3(spec.sizeMeters.x, spec.sizeMeters.y, spec.sizeMeters.z)
        return ModelEntity(mesh, material).apply {
            setName(spec.entityName)
            components[TransformComponent::class.java]?.apply {
                setPosition(Vector3(spec.position.x, spec.position.y, spec.position.z))
                setEulerAngles(EulerAngles(14f, 24f, 0f))
                val s = SpatialScenePalette.scaleFor(spec.selected)
                scaleVector = Vector3(s, s, s)
            }
            attachInteractiveBox(this, sizeVec)
        }
    }

    fun applyMaterial(entity: Entity, material: UnlitMaterial, visible: Boolean = true) {
        entity.components[ModelComponent::class.java]?.apply {
            isVisible = visible
            if (materials.size == 0) {
                materials.add(material)
            } else if (materials[0] != material) {
                materials[0] = material
            }
        }
    }

    fun applyEntityVisualState(
        entity: Entity,
        material: UnlitMaterial,
        selected: Boolean,
    ) {
        applyMaterial(entity, material, visible = true)
        val s = SpatialScenePalette.scaleFor(selected)
        entity.components[TransformComponent::class.java]?.scaleVector = Vector3(s, s, s)
    }

    /**
     * Builds a themed 3D studio backdrop with stateful app-health beacon props on left/right pillars
     * and an architectural horizon trim bar.
     */
    fun createThemedStudioBackdrop(
        wallMesh: MeshResource,
        floorMesh: MeshResource,
        pillarMesh: MeshResource,
        trimMesh: MeshResource,
        beaconMesh: MeshResource,
        wallMaterial: UnlitMaterial,
        floorMaterial: UnlitMaterial,
        pillarMaterial: UnlitMaterial,
        trimMaterial: UnlitMaterial,
        beaconMaterial: UnlitMaterial,
    ): Entity {
        val root = Entity().apply { setName("spatial_studio_backdrop") }

        val backWall = ModelEntity(wallMesh, wallMaterial).apply {
            setName("backdrop_back_wall")
            components[TransformComponent::class.java]?.setPosition(Vector3(0f, 1.85f, -3.2f))
        }
        val floorDeck = ModelEntity(floorMesh, floorMaterial).apply {
            setName("backdrop_floor_deck")
            components[TransformComponent::class.java]?.setPosition(Vector3(0f, 0.02f, -1.6f))
        }
        val horizonTrim = ModelEntity(trimMesh, trimMaterial).apply {
            setName("backdrop_horizon_trim")
            components[TransformComponent::class.java]?.setPosition(Vector3(0f, 2.55f, -3.1f))
        }
        val leftPillar = ModelEntity(pillarMesh, pillarMaterial).apply {
            setName("backdrop_left_pillar")
            components[TransformComponent::class.java]?.setPosition(Vector3(-1.95f, 1.35f, -2.45f))
        }
        val rightPillar = ModelEntity(pillarMesh, pillarMaterial).apply {
            setName("backdrop_right_pillar")
            components[TransformComponent::class.java]?.setPosition(Vector3(1.95f, 1.35f, -2.45f))
        }
        val leftBeacon = ModelEntity(beaconMesh, beaconMaterial).apply {
            setName("backdrop_left_beacon")
            components[TransformComponent::class.java]?.setPosition(Vector3(-1.95f, 2.28f, -2.35f))
        }
        val rightBeacon = ModelEntity(beaconMesh, beaconMaterial).apply {
            setName("backdrop_right_beacon")
            components[TransformComponent::class.java]?.setPosition(Vector3(1.95f, 2.28f, -2.35f))
        }

        root.addChild(backWall)
        root.addChild(floorDeck)
        root.addChild(horizonTrim)
        root.addChild(leftPillar)
        root.addChild(rightPillar)
        root.addChild(leftBeacon)
        root.addChild(rightBeacon)
        return root
    }

    private fun computeBounds(positions: List<Vector3>): BoundingBox {
        var minX = Float.POSITIVE_INFINITY
        var minY = Float.POSITIVE_INFINITY
        var minZ = Float.POSITIVE_INFINITY
        var maxX = Float.NEGATIVE_INFINITY
        var maxY = Float.NEGATIVE_INFINITY
        var maxZ = Float.NEGATIVE_INFINITY
        for (p in positions) {
            minX = min(minX, p.x)
            minY = min(minY, p.y)
            minZ = min(minZ, p.z)
            maxX = max(maxX, p.x)
            maxY = max(maxY, p.y)
            maxZ = max(maxZ, p.z)
        }
        val center = Vector3((minX + maxX) * 0.5f, (minY + maxY) * 0.5f, (minZ + maxZ) * 0.5f)
        val halfExtent = Vector3((maxX - minX) * 0.5f, (maxY - minY) * 0.5f, (maxZ - minZ) * 0.5f)
        return BoundingBox(center = center, halfExtent = halfExtent)
    }
}
