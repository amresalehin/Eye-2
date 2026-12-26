package com.amresalehin.emregallery.people.data

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.amresalehin.emregallery.people.engine.RawFaceDetection
import com.amresalehin.emregallery.people.engine.YoloFaceConstants
import com.amresalehin.emregallery.people.engine.YoloFacePipeline
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.math.cos
import kotlin.math.sin

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class PeopleUxFixesTest {

    private lateinit var context: Context
    private lateinit var store: FaceClusterStore
    private val engineId = YoloFaceConstants.ENGINE_ID

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        FaceClusterStore.resetInstanceForRestore()
        context.deleteDatabase(FaceClusterStore.DB_NAME)
        store = FaceClusterStore.getInstance(context)
    }

    @After
    fun tearDown() {
        FaceClusterStore.resetInstanceForRestore()
        context.deleteDatabase(FaceClusterStore.DB_NAME)
    }

    private fun unitVec(angleRad: Double): FloatArray =
        YoloFacePipeline.l2Normalize(floatArrayOf(cos(angleRad).toFloat(), sin(angleRad).toFloat(), 0f, 0f))

    @Test
    fun findMergeSuggestions_returnsMoreThanTenPairsWithoutCap() {
        // 6 distinct people separated by 0.14 rad (~0.01 cosine distance between neighbors, max ~0.24 across span)
        // Strict recluster keeps all 6 separate; merge suggestions with maxDistance = 0.30 should produce C(6,2) = 15 pairs.
        val personCount = 6
        for (i in 0 until personCount) {
            val emb = unitVec(i * 0.14)
            store.replaceFacesForMedia(
                "content://cap/$i/a",
                listOf(RawFaceDetection(0.1f, 0.1f, 0.4f, 0.4f, 0.95f, embedding = emb)),
                1000L + i * 10L,
                engineId
            )
            store.replaceFacesForMedia(
                "content://cap/$i/b",
                listOf(RawFaceDetection(0.1f, 0.1f, 0.4f, 0.4f, 0.95f, embedding = emb)),
                2000L + i * 10L,
                engineId
            )
        }
        store.reclusterAll(distanceThreshold = 0.005, engineId = engineId)
        val people = store.loadVisiblePeopleCached(engineId)
        assertEquals(personCount, people.size)

        val suggestions = store.findMergeSuggestions(engineId = engineId, maxDistance = 0.30)
        assertTrue("Expected >10 merge suggestions without cap, got ${suggestions.size}", suggestions.size > 10)
        assertEquals(15, suggestions.size)
    }

    @Test
    fun recentCorrections_includeFacePreviewsForRenameMergeRemoveAndAssign() {
        val embA = unitVec(0.0)
        val embB = unitVec(Math.PI / 2.0)
        store.replaceFacesForMedia("content://prev/a1", listOf(RawFaceDetection(0.1f, 0.1f, 0.4f, 0.4f, 0.95f, embedding = embA)), 1000L, engineId)
        store.replaceFacesForMedia("content://prev/a2", listOf(RawFaceDetection(0.2f, 0.2f, 0.5f, 0.5f, 0.95f, embedding = embA)), 2000L, engineId)
        store.replaceFacesForMedia("content://prev/b1", listOf(RawFaceDetection(0.15f, 0.15f, 0.45f, 0.45f, 0.95f, embedding = embB)), 3000L, engineId)
        store.replaceFacesForMedia("content://prev/b2", listOf(RawFaceDetection(0.25f, 0.25f, 0.55f, 0.55f, 0.95f, embedding = embB)), 4000L, engineId)
        store.reclusterAll(distanceThreshold = 0.20, engineId = engineId)

        val people = store.loadVisiblePeopleCached(engineId)
        assertEquals(2, people.size)
        val p1 = people[0]
        val p2 = people[1]

        store.renamePerson(p1.id, "Alice")
        store.removeFaceFromPerson("content://prev/a2", 0, engineId)
        store.assignFacesToPerson(listOf("content://prev/a2" to 0), p2.id, engineId)
        store.mergePeople(p2.id, p1.id)

        val history = store.getRecentCorrections(engineId, limit = 10)
        val mergeEntry = history.first { it.actionType == "merge" }
        val assignEntry = history.first { it.actionType == "assign_face" }
        val removeEntry = history.first { it.actionType == "remove_face" }
        val renameEntry = history.first { it.actionType == "rename" }

        assertNotNull("Rename entry should include face preview", renameEntry.previewMediaUri)
        assertNotNull("Rename entry should include face bounds", renameEntry.previewBounds)

        assertEquals("content://prev/a2", removeEntry.previewMediaUri)
        assertNotNull(removeEntry.previewBounds)

        assertEquals("content://prev/a2", assignEntry.previewMediaUri)
        assertNotNull(assignEntry.previewBounds)

        assertNotNull("Merge entry should include primary target preview", mergeEntry.previewMediaUri)
        assertNotNull("Merge entry should include secondary source preview", mergeEntry.secondaryPreviewMediaUri)
    }

    @Test
    fun undoCorrection_undoesOlderNonLatestEntryWhilePreservingNewerHistory() {
        val embA = unitVec(0.0)
        val embB = unitVec(Math.PI / 2.0)
        store.replaceFacesForMedia("content://undo/a1", listOf(RawFaceDetection(0.1f, 0.1f, 0.4f, 0.4f, 0.95f, embedding = embA)), 1000L, engineId)
        store.replaceFacesForMedia("content://undo/a2", listOf(RawFaceDetection(0.15f, 0.15f, 0.45f, 0.45f, 0.95f, embedding = embA)), 1500L, engineId)
        store.replaceFacesForMedia("content://undo/b1", listOf(RawFaceDetection(0.1f, 0.1f, 0.4f, 0.4f, 0.95f, embedding = embB)), 2000L, engineId)
        store.replaceFacesForMedia("content://undo/b2", listOf(RawFaceDetection(0.15f, 0.15f, 0.45f, 0.45f, 0.95f, embedding = embB)), 2500L, engineId)
        store.reclusterAll(distanceThreshold = 0.20, engineId = engineId)

        val people = store.loadVisiblePeopleCached(engineId)
        assertEquals(2, people.size)
        val personA = people[0]
        val personB = people[1]

        store.renamePerson(personA.id, "Alice")
        store.renamePerson(personB.id, "Bob")

        val before = store.getRecentCorrections(engineId, limit = 10)
        assertEquals(2, before.size)
        val latestBobEntry = before[0]
        val olderAliceEntry = before[1]
        assertTrue(latestBobEntry.description.contains("Bob"))
        assertTrue(olderAliceEntry.description.contains("Alice"))

        // Undo the older (non-latest) entry specifically
        val msg = store.undoCorrection(olderAliceEntry.id, engineId)
        assertNotNull(msg)

        val afterPeople = store.loadVisiblePeopleCached(engineId).associateBy { it.id }
        assertEquals("", afterPeople[personA.id]?.displayName)
        assertEquals("Bob", afterPeople[personB.id]?.displayName)

        val remaining = store.getRecentCorrections(engineId, limit = 10)
        assertEquals(1, remaining.size)
        assertEquals(latestBobEntry.id, remaining.first().id)
    }
}
