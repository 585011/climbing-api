package com.example.climbingapi.repository

import com.example.climbingapi.model.WallPhotoSubmission
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.jdbc.core.RowMapper
import org.springframework.stereotype.Repository
import java.time.OffsetDateTime

@Repository
class WallPhotoSubmissionRepository(
    private val jdbcTemplate: JdbcTemplate
) {

    private val rowMapper = RowMapper { rs, _ ->
        WallPhotoSubmission(
            id = rs.getInt("id"),
            wallId = rs.getInt("wall_id"),
            wallName = rs.getString("wall_name"),
            areaId = rs.getInt("area_id"),
            areaName = rs.getString("area_name"),
            userId = rs.getInt("user_id"),
            userDisplayName = rs.getString("display_name"),
            photoKey = rs.getString("photo_key"),
            status = rs.getString("status"),
            rightsConfirmedAt = rs.getObject("rights_confirmed_at", OffsetDateTime::class.java),
            createdAt = rs.getObject("created_at", OffsetDateTime::class.java),
            reviewedAt = rs.getObject("reviewed_at", OffsetDateTime::class.java)
        )
    }

    /** Fails with a unique violation (409) if the climber already has a pending photo of this wall. */
    fun create(wallId: Int, userId: Int, photoKey: String): WallPhotoSubmission {
        val id = jdbcTemplate.queryForObject(
            """
            INSERT INTO wall_photo_submissions (wall_id, user_id, photo_key, rights_confirmed_at)
            VALUES (?, ?, ?, now())
            RETURNING id
            """.trimIndent(),
            Int::class.java, wallId, userId, photoKey
        ) ?: error("INSERT RETURNING returned no row")
        return findById(id) ?: error("Photo Submission vanished: $id")
    }

    fun findById(id: Int): WallPhotoSubmission? =
        jdbcTemplate.query("$SELECT WHERE s.id = ?", rowMapper, id).firstOrNull()

    /** Locks the submission row (not the wall or user) so two admins can't review it at once. */
    fun findByIdForUpdate(id: Int): WallPhotoSubmission? =
        jdbcTemplate.query("$SELECT WHERE s.id = ? FOR UPDATE OF s", rowMapper, id).firstOrNull()

    fun findPending(page: Int, size: Int): List<WallPhotoSubmission> =
        jdbcTemplate.query(
            "$SELECT WHERE s.status = 'pending' ORDER BY s.created_at, s.id LIMIT ? OFFSET ?",
            rowMapper, size, page * size
        )

    fun countPending(): Int =
        jdbcTemplate.queryForObject(
            "SELECT COUNT(*) FROM wall_photo_submissions WHERE status = 'pending'", Int::class.java
        ) ?: 0

    fun countPendingByUser(userId: Int): Int =
        jdbcTemplate.queryForObject(
            "SELECT COUNT(*) FROM wall_photo_submissions WHERE status = 'pending' AND user_id = ?",
            Int::class.java, userId
        ) ?: 0

    /** The climber's own submissions, newest first. */
    fun findByUser(userId: Int, limit: Int): List<WallPhotoSubmission> =
        jdbcTemplate.query(
            "$SELECT WHERE s.user_id = ? ORDER BY s.created_at DESC, s.id DESC LIMIT ?",
            rowMapper, userId, limit
        )

    /** Approves or rejects: the photo object has been copied or deleted, so the key is cleared. */
    fun markReviewed(id: Int, status: String, reviewerId: Int?): WallPhotoSubmission? {
        jdbcTemplate.update(
            """
            UPDATE wall_photo_submissions
            SET status = ?, photo_key = NULL, reviewed_at = now(), reviewed_by = ?
            WHERE id = ? AND status = 'pending'
            """.trimIndent(),
            status, reviewerId, id
        )
        return findById(id)
    }

    fun findPendingPhotoKeysByUserId(userId: Int): List<String> =
        jdbcTemplate.queryForList(
            "SELECT photo_key FROM wall_photo_submissions WHERE user_id = ? AND status = 'pending' AND photo_key IS NOT NULL",
            String::class.java, userId
        )

    fun deleteById(id: Int): Boolean =
        jdbcTemplate.update("DELETE FROM wall_photo_submissions WHERE id = ?", id) == 1

    private companion object {
        const val SELECT = """
            SELECT s.id, s.wall_id, w.name AS wall_name, w.area_id, a.name AS area_name,
                   s.user_id, u.display_name, s.photo_key, s.status,
                   s.rights_confirmed_at, s.created_at, s.reviewed_at
            FROM wall_photo_submissions s
            JOIN walls w ON w.id = s.wall_id
            JOIN climbing_areas a ON a.id = w.area_id
            JOIN users u ON u.id = s.user_id
        """
    }
}
