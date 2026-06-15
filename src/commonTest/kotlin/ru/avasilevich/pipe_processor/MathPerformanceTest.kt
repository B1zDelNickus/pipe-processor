package ru.avasilevich.pipe_processor

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.junit.jupiter.api.Test
import kotlin.math.E
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.log
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.random.Random
import kotlin.system.measureTimeMillis
import kotlin.test.assertTrue

class MathPerformanceTest {

    companion object {
        private const val MATRIX_SIZE = 120
        private const val TRIAL_COUNT = 5
        private val CPU_COUNT = Runtime.getRuntime().availableProcessors()
    }

    data class MathContext(
        var matrices: List<DoubleArray> = listOf(),
        var results: MutableList<Double> = mutableListOf()
    )

    private fun heavyMathWork(): Double {
        var result = 0.0
        for (i in 1..5_000_000) {
            result += sin(i.toDouble()) * cos(i.toDouble())
            result += sqrt(abs(result) + 1.0)
            result = log(result + 1.0, E)
        }
        return result
    }

    private fun matrixMultiply(a: DoubleArray, b: DoubleArray, size: Int): DoubleArray {
        val result = DoubleArray(size * size)
        for (i in 0 until size) {
            for (j in 0 until size) {
                var sum = 0.0
                for (k in 0 until size) {
                    sum += a[i * size + k] * b[k * size + j]
                }
                result[i * size + j] = sum
            }
        }
        return result
    }

    private fun generateRandomMatrix(size: Int): DoubleArray {
        return DoubleArray(size * size) { Random.nextDouble() }
    }

    private fun createTestMatrices(count: Int): List<DoubleArray> {
        return List(count) { generateRandomMatrix(MATRIX_SIZE) }
    }

    // ==========================================
    // 1. Sequential WITHOUT tool (pure Kotlin)
    // ==========================================
    @Test
    fun `sequential pure kotlin - heavy math`() {
        val times = (1..TRIAL_COUNT).map {
            val matrices = createTestMatrices(8)
            measureTimeMillis {
                matrices.forEach { matrixMultiply(it, it, MATRIX_SIZE) }
                heavyMathWork()
            }
        }
        val avgPure = times.average()
        println("=== Sequential PURE KOTLIN ===")
        println("Times: $times")
        println("Average: ${avgPure}ms")
        assertTrue(avgPure > 0)
    }

    // ==========================================
    // 2. Sequential WITH tool
    // ==========================================
    @Test
    fun `sequential with tool - heavy math`() {
        val times = (1..TRIAL_COUNT).map {
            val ctx = MathContext(matrices = createTestMatrices(8))
            val proc = processor<MathContext> {
                exec {
                    matrices.forEach { matrixMultiply(it, it, MATRIX_SIZE) }
                    results.add(heavyMathWork())
                }
            }
            measureTimeMillis {
                runBlocking { proc.exec(ctx) }
            }
        }
        val avgSync = times.average()
        println("=== Sequential WITH TOOL ===")
        println("Times: $times")
        println("Average: ${avgSync}ms")
        assertTrue(avgSync > 0)
    }

    // ==========================================
    // 3. Parallel WITH tool (subProcessor, N consumers on Default dispatcher)
    // ==========================================
    @Test
    fun `parallel with tool - heavy math via subProcessor`() {
        val consumerCount = CPU_COUNT
        val operationCount = CPU_COUNT * 2
        val times = (1..TRIAL_COUNT).map {
            val matrices = createTestMatrices(operationCount)
            val ctx = MathContext(matrices = matrices)
            val proc = processor<MathContext> {
                subProcessor<Int> {
                    coroutineContext { Dispatchers.Default }
                    joinersNumber { consumerCount }
                    bufferSize { consumerCount }

                    split {
                        matrices.indices.asSequence()
                    }

                    exec {
                        val matrix = matrices[this]
                        matrixMultiply(matrix, matrix, MATRIX_SIZE)
                        heavyMathWork()
                    }

                    join { joining: Int ->
                        results.add(joining.toDouble())
                    }
                }
            }
            measureTimeMillis {
                runBlocking { proc.exec(ctx) }
            }
        }
        val avgParallel = times.average()
        println("=== Parallel WITH TOOL (subProcessor, $consumerCount consumers, $operationCount ops) ===")
        println("Times: $times")
        println("Average: ${avgParallel}ms")
        assertTrue(avgParallel > 0)
    }

    // ==========================================
    // 4. Parallel WITH tool (parallelExecution in Processor)
    // ==========================================
    @Test
    fun `parallel with tool - heavy math via parallelExecution`() {
        val handlerCount = CPU_COUNT
        val times = (1..TRIAL_COUNT).map {
            val ctx = MathContext(matrices = createTestMatrices(8))
            val proc = processor<MathContext> {
                parallelExecution()
                repeat(handlerCount) {
                    exec {
                        matrices.forEach { matrixMultiply(it, it, MATRIX_SIZE) }
                        heavyMathWork()
                    }
                }
            }
            measureTimeMillis {
                runBlocking {
                    withContext(Dispatchers.Default) {
                        proc.exec(ctx)
                    }
                }
            }
        }
        val avgParallelExec = times.average()
        println("=== Parallel WITH TOOL (parallelExecution, $handlerCount handlers) ===")
        println("Times: $times")
        println("Average: ${avgParallelExec}ms")
        assertTrue(avgParallelExec > 0)
    }

    // ==========================================
    // 5. Stress test: sequential vs parallel with many operations
    // ==========================================
    @Test
    fun `stress test - sequential vs parallel with many operations`() {
        val operationCount = CPU_COUNT * 5

        val timeSequential = measureTimeMillis {
            val ctx = MathContext()
            val proc = processor<MathContext> {
                repeat(operationCount) {
                    exec {
                        results.add(heavyMathWork())
                    }
                }
            }
            runBlocking { proc.exec(ctx) }
        }

        val timeParallel = measureTimeMillis {
            val ctx = MathContext()
            val proc = processor<MathContext> {
                subProcessor<Int> {
                    coroutineContext { Dispatchers.Default }
                    joinersNumber { CPU_COUNT }
                    bufferSize { CPU_COUNT * 2 }

                    split {
                        (1..operationCount).asSequence()
                    }

                    exec {
                        heavyMathWork()
                    }

                    join { joining: Int ->
                        results.add(joining.toDouble())
                    }
                }
            }
            runBlocking { proc.exec(ctx) }
        }

        println("=== STRESS TEST ($operationCount operations, $CPU_COUNT CPUs) ===")
        println("Sequential: ${timeSequential}ms")
        println("Parallel ($CPU_COUNT consumers): ${timeParallel}ms")
        if (timeParallel > 0) println("Speedup: ${timeSequential.toDouble() / timeParallel}x")
        assertTrue(timeParallel > 0)
        assertTrue(timeSequential > 0)
    }
}
