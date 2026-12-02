package com.mindguard.ai.data.repository

import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.SetOptions
import com.mindguard.ai.data.model.Professional
import com.mindguard.ai.data.model.Slot
import com.mindguard.ai.utils.Resource
import kotlinx.coroutines.tasks.await
import java.util.UUID

interface ProfessionalRepository {
    suspend fun getProfessionals(
        specialty: String? = null,
        language: String? = null,
        onlyVerified: Boolean = false
    ): Resource<List<Professional>>

    suspend fun getProfessionalById(professionalId: String): Resource<Professional>
    suspend fun getAvailableSlots(professionalId: String): Resource<List<Slot>>
    suspend fun getAllSlotsForProfessional(professionalId: String): Resource<List<Slot>>
    suspend fun createAvailabilitySlot(professionalId: String, startTime: Long, endTime: Long): Resource<Slot>
    suspend fun deleteAvailabilitySlot(slotId: String, professionalId: String): Resource<Unit>
    suspend fun updateProfessionalProfile(
        professionalId: String,
        name: String,
        title: String,
        qualifications: String,
        specialty: String,
        bio: String,
        fee: Double,
        experienceYears: Int,
        languages: List<String>
    ): Resource<Unit>
}

class ProfessionalRepositoryImpl(
    firestoreInstance: FirebaseFirestore? = null
) : ProfessionalRepository {

    private val firestore: FirebaseFirestore by lazy {
        firestoreInstance ?: FirebaseFirestore.getInstance()
    }

    override suspend fun getProfessionals(
        specialty: String?,
        language: String?,
        onlyVerified: Boolean
    ): Resource<List<Professional>> {
        return try {
            val snapshot = firestore.collection("professionals").get().await()
            var list: List<Professional> = snapshot.toObjects(Professional::class.java)

            if (onlyVerified) {
                list = list.filter { it.isVerified }
            }

            if (!specialty.isNullOrBlank() && specialty != "All" && specialty != "All Specialties") {
                list = list.filter {
                    it.specialty.contains(specialty, ignoreCase = true) ||
                        it.title.contains(specialty, ignoreCase = true)
                }
            }

            if (!language.isNullOrBlank() && language != "All") {
                list = list.filter { prof ->
                    prof.languages.any { it.equals(language, ignoreCase = true) }
                }
            }

            // Show verified clinicians first, then by rating and experience
            list = list.sortedWith(
                compareByDescending<Professional> { it.isVerified }
                    .thenByDescending { it.rating }
                    .thenByDescending { it.experienceYears }
            )

            Resource.Success(list)
        } catch (e: Exception) {
            Resource.Error(e.localizedMessage ?: "Failed to retrieve professionals from database", e)
        }
    }

    override suspend fun getProfessionalById(professionalId: String): Resource<Professional> {
        if (professionalId.isBlank()) return Resource.Error("Invalid practitioner identifier")
        return try {
            val doc = firestore.collection("professionals").document(professionalId).get().await()
            if (doc.exists()) {
                val prof = doc.toObject(Professional::class.java)
                if (prof != null) return Resource.Success(prof)
            }
            Resource.Error("Professional record not found in database")
        } catch (e: Exception) {
            Resource.Error(e.localizedMessage ?: "Failed to retrieve professional details", e)
        }
    }

    override suspend fun getAvailableSlots(professionalId: String): Resource<List<Slot>> {
        if (professionalId.isBlank()) return Resource.Error("Invalid practitioner identifier")
        return try {
            val now = System.currentTimeMillis()
            val snapshot = firestore.collection("availability")
                .whereEqualTo("professionalId", professionalId)
                .whereEqualTo("isBooked", false)
                .get()
                .await()

            val slots = snapshot.toObjects(Slot::class.java)
                .filter { it.startTime > now }
                .sortedBy { it.startTime }

            Resource.Success(slots)
        } catch (e: Exception) {
            Resource.Error(e.localizedMessage ?: "Failed to fetch slots from database", e)
        }
    }

    override suspend fun getAllSlotsForProfessional(professionalId: String): Resource<List<Slot>> {
        if (professionalId.isBlank()) return Resource.Error("Invalid practitioner identifier")
        return try {
            val snapshot = firestore.collection("availability")
                .whereEqualTo("professionalId", professionalId)
                .get()
                .await()

            val slots = snapshot.toObjects(Slot::class.java)
                .sortedBy { it.startTime }

            Resource.Success(slots)
        } catch (e: Exception) {
            Resource.Error(e.localizedMessage ?: "Failed to fetch schedule slots", e)
        }
    }

    override suspend fun createAvailabilitySlot(
        professionalId: String,
        startTime: Long,
        endTime: Long
    ): Resource<Slot> {
        if (professionalId.isBlank()) return Resource.Error("Clinician authentication required")
        if (endTime <= startTime) return Resource.Error("Slot end time must be after start time")
        if (startTime <= System.currentTimeMillis()) return Resource.Error("Cannot create availability slot in the past")

        return try {
            // Check for overlapping slots owned by the clinician
            val existingSnap = firestore.collection("availability")
                .whereEqualTo("professionalId", professionalId)
                .get()
                .await()
            val existing = existingSnap.toObjects(Slot::class.java)
            val hasOverlap = existing.any { slot ->
                startTime < slot.endTime && endTime > slot.startTime
            }
            if (hasOverlap) {
                return Resource.Error("This time overlaps an existing slot in your schedule")
            }

            val slotId = "slot_${professionalId.take(8)}_${UUID.randomUUID().toString().take(8)}"
            val slot = Slot(
                slotId = slotId,
                professionalId = professionalId,
                startTime = startTime,
                endTime = endTime,
                isBooked = false,
                bookedByUserId = null
            )

            val slotMap = hashMapOf<String, Any?>(
                "slotId" to slot.slotId,
                "professionalId" to slot.professionalId,
                "startTime" to slot.startTime,
                "endTime" to slot.endTime,
                "isBooked" to false,
                "bookedByUserId" to null,
                "status" to "available",
                "createdAt" to System.currentTimeMillis()
            )
            firestore.collection("availability").document(slotId).set(slotMap).await()
            Resource.Success(slot)
        } catch (e: Exception) {
            Resource.Error(e.localizedMessage ?: "Failed to publish availability slot", e)
        }
    }

    override suspend fun deleteAvailabilitySlot(slotId: String, professionalId: String): Resource<Unit> {
        return try {
            val docRef = firestore.collection("availability").document(slotId)
            val doc = docRef.get().await()
            if (!doc.exists()) return Resource.Error("Slot not found")
            if (doc.getString("professionalId") != professionalId) {
                return Resource.Error("Unauthorized to modify another clinician's slot")
            }
            if (doc.getBoolean("isBooked") == true) {
                return Resource.Error("Cannot delete a slot with an active booking")
            }
            docRef.delete().await()
            Resource.Success(Unit)
        } catch (e: Exception) {
            Resource.Error(e.localizedMessage ?: "Failed to delete availability slot", e)
        }
    }

    override suspend fun updateProfessionalProfile(
        professionalId: String,
        name: String,
        title: String,
        qualifications: String,
        specialty: String,
        bio: String,
        fee: Double,
        experienceYears: Int,
        languages: List<String>
    ): Resource<Unit> {
        return try {
            val updates = mapOf<String, Any>(
                "professionalId" to professionalId,
                "name" to name.trim(),
                "title" to title.trim(),
                "qualifications" to qualifications.trim(),
                "specialty" to specialty.trim(),
                "bio" to bio.trim(),
                "consultationFee" to fee.coerceAtLeast(0.0),
                "experienceYears" to experienceYears.coerceAtLeast(0),
                "languages" to languages.ifEmpty { listOf("English") },
                "updatedAt" to System.currentTimeMillis()
            )
            firestore.collection("professionals").document(professionalId)
                .set(updates, SetOptions.merge())
                .await()
            Resource.Success(Unit)
        } catch (e: Exception) {
            Resource.Error(e.localizedMessage ?: "Failed to update clinician profile", e)
        }
    }
}
