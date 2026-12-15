package com.jarvis.assistant.pro

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession

/** Fixed float32 MatMul + Add graph. Coefficients fitted locally; no external model download. */
internal object QuantOnnxScorer {
    internal const val MODEL_HEX = "080812064a41525649533ac0010a200a0866656174757265730a07776569676874731203646f7422064d61744d756c0a1c0a03646f740a0462696173120a70726564696374696f6e220341646412117175616e745f72696467655f73636f72655a1a0a086665617475726573120e0a0c080112080a0208010a0208035a190a0777656967687473120e0a0c080112080a0208030a0208015a160a0462696173120e0a0c080112080a0208010a020801621c0a0a70726564696374696f6e120e0a0c080112080a0208010a0208014202100d"
    private val model = MODEL_HEX.chunked(2).map { it.toInt(16).toByte() }.toByteArray()
    fun score(features:DoubleArray,weights:DoubleArray,bias:Double):Double? {
        if(features.size!=3 || weights.size!=3 ||
            !features.all{it.toFloat().isFinite()} || !weights.all{it.toFloat().isFinite()} || !bias.toFloat().isFinite()) return null
        return try {
            val env=OrtEnvironment.getEnvironment()
            OrtSession.SessionOptions().use { options ->
                options.setIntraOpNumThreads(1)
                env.createSession(model,options).use { session ->
                    OnnxTensor.createTensor(env,arrayOf(FloatArray(3){features[it].toFloat()})).use { x ->
                        OnnxTensor.createTensor(env,Array(3){floatArrayOf(weights[it].toFloat())}).use { w ->
                            OnnxTensor.createTensor(env,arrayOf(floatArrayOf(bias.toFloat()))).use { c ->
                                session.run(mapOf("features" to x,"weights" to w,"bias" to c)).use { result ->
                                    val value=result.get(0).value as? Array<*>
                                    (value?.singleOrNull() as? FloatArray)?.singleOrNull()?.toDouble()?.takeIf{it.isFinite()}
                                }
                            }
                        }
                    }
                }
            }
        } catch (_:Exception){null} catch (_:LinkageError){null}
    }
}
