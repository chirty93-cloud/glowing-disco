package com.example.engine

import com.example.model.Vec3
import kotlin.math.min

/** A posed segment in world space. Matrix columns are its scaled local axes. */
internal class MorphObstacle(item: RenderItem) {
    private val matrix = item.modelMatrix
    val center = Vec3(matrix[12], matrix[13], matrix[14])
    val x = Vec3(matrix[0], matrix[1], matrix[2])
    val y = Vec3(matrix[4], matrix[5], matrix[6])
    val z = Vec3(matrix[8], matrix[9], matrix[10])
    val size = Vec3(x.length(), y.length(), z.length())
    // Shorten wide torso capsules so their rounded ends don't cover adjacent segments.
    val radius = (size.x + size.z) * .23f
    val halfAxis = y * (.5f - .7f * radius / size.y).coerceAtLeast(.08f)
}

/** Fade outward movement near another posed body segment without moving the skeleton. */
internal data class MorphClearance(val size: Vec3, val neighbors: List<Capsule>) {
    data class Capsule(val start: Vec3, val axis: Vec3, val radius: Float) {
        private val lengthSquared = axis.dot(axis).coerceAtLeast(1e-10f)

        fun separation(point: Vec3): Vec3 {
            val offset = point - start
            return offset - axis * (offset.dot(axis) / lengthSquared).coerceIn(0f, 1f)
        }
    }

    fun limit(x: Float, y: Float, z: Float, dx: Float, dz: Float): Float {
        val point = Vec3(x * size.x, y * size.y, z * size.z)
        val delta = Vec3(dx * size.x, 0f, dz * size.z)
        val travel = delta.length()
        if (travel < 1e-7f) return 1f
        var room = 1f
        for (neighbor in neighbors) {
            val separation = neighbor.separation(point)
            if (delta.dot(separation) >= 0f) continue
            val gap = separation.length() - neighbor.radius
            // Share the gap when both surfaces expand. A reduction can still open the fold.
            room = min(room, gap / (2f * travel + .04f * size.z))
            if (room <= 0f) return 0f
        }
        return room * room * (3f - 2f * room)
    }

    companion object {
        fun forSegment(self: MorphObstacle, obstacles: List<MorphObstacle>): MorphClearance? {
            val reach = self.size.length() * .75f
            val neighbors = mutableListOf<Capsule>()
            val x = self.x.normalized()
            val y = self.y.normalized()
            val z = self.z.normalized()
            fun local(v: Vec3) = Vec3(v.dot(x), v.dot(y), v.dot(z))
            for (other in obstacles) {
                if (other === self) continue
                val offset = other.center - self.center
                if (offset.length() > reach + other.radius + other.halfAxis.length()) continue
                neighbors.add(Capsule(local(offset - other.halfAxis), local(other.halfAxis * 2f), other.radius))
            }
            return if (neighbors.isEmpty()) null else MorphClearance(self.size, neighbors)
        }
    }
}
