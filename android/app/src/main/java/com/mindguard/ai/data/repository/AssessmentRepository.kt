package com.mindguard.ai.data.repository

import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.Query
import com.google.firebase.firestore.SetOptions
import com.mindguard.ai.data.local.QuestionnaireLocalDataSource
import com.mindguard.ai.data.model.AssessmentResult
import com.mindguard.ai.data.model.Question
import com.mindguard.ai.data.model.QuestionCategory
import com.mindguard.ai.ml.FeatureMapper
import com.mindguard.ai.ml.ModelManager
import com.mindguard.ai.utils.Resource
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext
import java.util.UUID

interface AssessmentRepository {
    suspend fun getQuestions(): List<Question>
    suspend fun getCategories(): List<QuestionCategory>
    suspend fun performAssessment(
        userId: String,
        answers: Map<String, Float>
    ): Resource<AssessmentResult>
    suspend fun getAssessmentHistory(userId: String): Resource<List<AssessmentResult>>
    suspend fun getLatestAssessment(userId: String): Resource<AssessmentResult?>
}

class AssessmentRepositoryImpl(
    private val localDataSource: QuestionnaireLocalDataSource,
    private val modelManager: ModelManager,
    private val firestore: FirebaseFirestore = FirebaseFirestore.getInstance()
) : AssessmentRepository {

    override suspend fun getQuestions(): List<Question> = localDataSource.getQuestions()

    override suspend fun getCategories(): List<QuestionCategory> = localDataSource.getCategories()

    override suspend fun performAssessment(
        userId: String,
        answers: Map<String, Float>
    ): Resource<AssessmentResult> = withContext(Dispatchers.Default) {
        try {
            // 1. Map answers to 36-feature input vector
            val featureVector = FeatureMapper.mapAnswersToFeatures(answers)
            val categoryScores = FeatureMapper.calculateCategoryScores(answers)

            // 2. Run on-device ONNX Random Forest inference
            val prediction = modelManager.runInference(featureVector)

            val effectiveUid = if (userId.isNotBlank()) userId else com.google.firebase.auth.FirebaseAuth.getInstance().currentUser?.uid.orEmpty()
            val assessmentId = UUID.randomUUID().toString()
            val result = AssessmentResult(
                assessmentId = assessmentId,
                userId = effectiveUid,
                riskLevel = prediction.riskLevel.name,
                overallScore = prediction.confidence,
                categoryScores = categoryScores,
                answers = answers,
                timestamp = System.currentTimeMillis(),
                modelVersion = "1.0.0",
                questionnaireVersion = "Q-V1"
            )

            // 3. Persist to Firestore: assessments/{assessmentId} and update user profile
            if (effectiveUid.isNotBlank()) {
                try {
                    firestore.collection("assessments").document(assessmentId).set(result.toMap(), SetOptions.merge()).await()
                    firestore.collection("users").document(effectiveUid).set(
                        mapOf(
                            "latestAssessmentId" to assessmentId,
                            "latestRiskLevel" to prediction.riskLevel.name,
                            "lastAssessmentTimestamp" to System.currentTimeMillis()
                        ),
                        SetOptions.merge()
                    ).await()
                } catch (e: Exception) {
                    // Non-fatal: Allow user to view on-device calculated result even if Firestore rules or offline
                }
            }

            Resource.Success(result)
        } catch (e: Exception) {
            Resource.Error(e.localizedMessage ?: "Failed to execute assessment", e)
        }
    }

    override suspend fun getAssessmentHistory(userId: String): Resource<List<AssessmentResult>> {
        return try {
            val snapshot = firestore.collection("assessments")
                .whereEqualTo("userId", userId)
                .orderBy("timestamp", Query.Direction.DESCENDING)
                .get()
                .await()
            
            val results = snapshot.documents.mapNotNull { doc ->
                doc.toObject(AssessmentResult::class.java)
            }
            Resource.Success(results)
        } catch (e: Exception) {
            Resource.Error(e.localizedMessage ?: "Failed to fetch assessment history", e)
        }
    }

    override suspend fun getLatestAssessment(userId: String): Resource<AssessmentResult?> {
        return try {
            val snapshot = firestore.collection("assessments")
                .whereEqualTo("userId", userId)
                .orderBy("timestamp", Query.Direction.DESCENDING)
                .limit(1)
                .get()
                .await()
            
            val result = snapshot.documents.firstOrNull()?.toObject(AssessmentResult::class.java)
            Resource.Success(result)
        } catch (e: Exception) {
            Resource.Error(e.localizedMessage ?: "Failed to fetch latest assessment", e)
        }
    }
}
