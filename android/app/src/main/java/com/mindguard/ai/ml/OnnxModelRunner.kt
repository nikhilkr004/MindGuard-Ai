package com.mindguard.ai.ml

import ai.onnxruntime.OnnxMap
import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import java.nio.FloatBuffer

class OnnxModelRunner(
    private val ortEnvironment: OrtEnvironment,
    private val session: OrtSession,
    private val modelVersion: String = "v1.0.0"
) {

    fun runInference(featureVector: FloatArray, questionnaireVersion: String = "Q-V1"): PredictionResult {
        val inputName = session.inputNames.iterator().next()
        val shape = longArrayOf(1, featureVector.size.toLong())
        val floatBuffer = FloatBuffer.wrap(featureVector)

        val inputTensor = OnnxTensor.createTensor(ortEnvironment, floatBuffer, shape)
        val results = session.run(mapOf(inputName to inputTensor))

        val predictedClassIndex = try {
            when (val labelVal = results[0].value) {
                is LongArray -> labelVal.firstOrNull()?.toInt() ?: 0
                is IntArray -> labelVal.firstOrNull() ?: 0
                else -> 0
            }
        } catch (_: Exception) {
            0
        }

        val riskLevel = when (predictedClassIndex) {
            0 -> RiskLevel.LOW
            1 -> RiskLevel.MODERATE
            else -> RiskLevel.HIGH
        }

        val probabilities = extractProbabilities(results, riskLevel)
        val confidence = probabilities[riskLevel] ?: 0.85f

        inputTensor.close()
        results.close()

        return PredictionResult(
            riskLevel = riskLevel,
            probabilityMap = probabilities,
            confidence = confidence,
            modelVersion = modelVersion,
            questionnaireVersion = questionnaireVersion
        )
    }

    private fun extractProbabilities(
        results: OrtSession.Result,
        predicted: RiskLevel
    ): Map<RiskLevel, Float> {
        if (results.size() > 1) {
            try {
                val probVal = results[1].value
                if (probVal is List<*> && probVal.isNotEmpty()) {
                    val first = probVal[0]
                    if (first is OnnxMap) {
                        val rawMap = first.value
                        val low = (rawMap[0L] as? Number)?.toFloat() ?: 0f
                        val mod = (rawMap[1L] as? Number)?.toFloat() ?: 0f
                        val high = (rawMap[2L] as? Number)?.toFloat() ?: 0f
                        if (low + mod + high > 0f) {
                            return mapOf(
                                RiskLevel.LOW to low,
                                RiskLevel.MODERATE to mod,
                                RiskLevel.HIGH to high
                            )
                        }
                    } else if (first is Map<*, *>) {
                        val low = (first[0L] as? Number ?: first[0] as? Number)?.toFloat() ?: 0f
                        val mod = (first[1L] as? Number ?: first[1] as? Number)?.toFloat() ?: 0f
                        val high = (first[2L] as? Number ?: first[2] as? Number)?.toFloat() ?: 0f
                        if (low + mod + high > 0f) {
                            return mapOf(
                                RiskLevel.LOW to low,
                                RiskLevel.MODERATE to mod,
                                RiskLevel.HIGH to high
                            )
                        }
                    }
                } else if (probVal is Array<*> && probVal.isNotEmpty()) {
                    val row = probVal[0] as? FloatArray
                    if (row != null && row.size >= 3) {
                        return mapOf(
                            RiskLevel.LOW to row[0],
                            RiskLevel.MODERATE to row[1],
                            RiskLevel.HIGH to row[2]
                        )
                    }
                }
            } catch (_: Exception) {}
        }

        return mapOf(
            RiskLevel.LOW to if (predicted == RiskLevel.LOW) 0.85f else 0.075f,
            RiskLevel.MODERATE to if (predicted == RiskLevel.MODERATE) 0.85f else 0.075f,
            RiskLevel.HIGH to if (predicted == RiskLevel.HIGH) 0.85f else 0.075f
        )
    }
}
