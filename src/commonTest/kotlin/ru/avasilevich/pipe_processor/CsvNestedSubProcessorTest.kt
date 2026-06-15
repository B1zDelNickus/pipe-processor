package ru.avasilevich.pipe_processor

import com.google.gson.Gson
import com.google.gson.GsonBuilder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.AfterAll
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.TestInstance
import java.io.File
import kotlin.system.measureTimeMillis
import kotlin.test.assertTrue

@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class CsvNestedSubProcessorTest {

    companion object {
        private const val TEST_DATA_DIR = "TEST_DATA"
        private const val CSV_DIR = "test_csv_input"
        private const val FILE_COUNT = 10
        private const val RECORDS_PER_FILE = 500
        private const val PARALLEL_CONSUMERS = 4
        private val CPU_COUNT = Runtime.getRuntime().availableProcessors()
    }

    private val gson: Gson = GsonBuilder().setPrettyPrinting().create()
    private lateinit var testDir: File
    private lateinit var outputDir: File

    @BeforeAll
    fun setup() {
        testDir = File(TEST_DATA_DIR)
        outputDir = File(TEST_DATA_DIR, "json_output")
        testDir.deleteRecursively()
        testDir.mkdirs()

        println("Generating $FILE_COUNT CSV files with $RECORDS_PER_FILE records each...")
        val files = CsvTestDataGenerator.generateCsvFiles(
            File(testDir, CSV_DIR),
            FILE_COUNT,
            RECORDS_PER_FILE
        )
        files.forEach { println("  Created: ${it.name} (${it.length()} bytes)") }
    }

    @AfterAll
    fun cleanup() {
        println("Test data留在 ${TEST_DATA_DIR}/ для проверки")
    }

    // ============================================
    // Context classes
    // ============================================
    data class CsvTestContext(
        val files: List<File> = listOf(),
        var processedFiles: MutableList<String> = mutableListOf()
    )

    data class CsvFileInfo(
        val fileName: String = "",
        val filePath: String = ""
    )

    data class CsvRecord(
        val fileName: String = "",
        val rowNum: Int = 0,
        val values: Map<String, String> = mapOf()
    )

    // ============================================
    // Helpers
    // ============================================
    private fun parseCsvFile(file: File): List<Map<String, String>> {
        val lines = file.readLines()
        if (lines.isEmpty()) return emptyList()
        val headers = lines[0].split(";")
        return lines.drop(1).map { line ->
            val values = line.split(";")
            headers.zip(values).toMap()
        }
    }

    private fun saveRecordAsJson(record: CsvRecord, outputBaseDir: File) {
        val csvFolder = File(outputBaseDir, record.fileName.removeSuffix(".csv"))
        csvFolder.mkdirs()
        val jsonFile = File(csvFolder, "row_${record.rowNum}.json")
        jsonFile.writeText(gson.toJson(record.values))
    }

    private fun getOutputDir(): File {
        val dir = File(TEST_DATA_DIR, "json_output")
        dir.mkdirs()
        return dir
    }

    // ============================================
    // 1. Sequential WITHOUT tool (pure Kotlin)
    // ============================================
    @Test
    fun `sequential pure kotlin - CSV to JSON`() {
        val csvDir = File(testDir, CSV_DIR)
        val files = csvDir.listFiles()!!.filter { it.extension == "csv" }
        val outputBase = File(getOutputDir(), "pure_kotlin")
        outputBase.mkdirs()

        val time = measureTimeMillis {
            files.forEach { file ->
                val records = parseCsvFile(file)
                records.forEachIndexed { index, values ->
                    val record = CsvRecord(
                        fileName = file.name,
                        rowNum = index + 1,
                        values = values
                    )
                    saveRecordAsJson(record, outputBase)
                }
            }
        }

        val totalRecords = FILE_COUNT * RECORDS_PER_FILE
        println("=== Sequential PURE KOTLIN (CSV→JSON) ===")
        println("Files: $FILE_COUNT, Records: $totalRecords")
        println("Time: ${time}ms")
        println("Output: ${outputBase.absolutePath}")
        assertTrue(time > 0)
    }

    // ============================================
    // 2. Sequential WITH tool
    // ============================================
    @Test
    fun `sequential with tool - CSV to JSON`() {
        val csvDir = File(testDir, CSV_DIR)
        val files = csvDir.listFiles()!!.filter { it.extension == "csv" }
        val outputBase = getOutputDir()

        val ctx = CsvTestContext(files = files)

        val proc = processor<CsvTestContext> {
            subProcessor<CsvFileInfo> {
                joinersNumber { 1 }
                bufferSize { -1 }

                split {
                    files.map { CsvFileInfo(it.name, it.absolutePath) }.asSequence()
                }

                exec {
                    val csvFile = File(filePath)
                    val records = parseCsvFile(csvFile)
                    records.forEachIndexed { index, values ->
                        val record = CsvRecord(fileName, index + 1, values)
                        saveRecordAsJson(record, File(outputBase, "sync_tool"))
                    }
                }

                join { joining: CsvFileInfo ->
                    processedFiles.add(joining.fileName)
                }
            }
        }

        val time = measureTimeMillis {
            runBlocking { proc.exec(ctx) }
        }

        val totalRecords = FILE_COUNT * RECORDS_PER_FILE
        println("=== Sequential WITH TOOL (CSV→JSON) ===")
        println("Files: $FILE_COUNT, Records: $totalRecords")
        println("Time: ${time}ms")
        assertTrue(time > 0)
    }

    // ============================================
    // 3. Parallel WITH tool (nested subProcessors)
    //    Outer: split by file → Inner: split by row
    // ============================================
    @Test
    fun `parallel nested subProcessors - CSV to JSON`() {
        val csvDir = File(testDir, CSV_DIR)
        val files = csvDir.listFiles()!!.filter { it.extension == "csv" }
        val outputBase = getOutputDir()

        val ctx = CsvTestContext(files = files)

        val proc = processor<CsvTestContext> {
            subProcessor<CsvFileInfo> {
                joinersNumber { 1 }
                bufferSize { -1 }

                split {
                    files.map { CsvFileInfo(it.name, it.absolutePath) }.asSequence()
                }

                subProcessor<CsvRecord> {
                    coroutineContext { Dispatchers.Default }
                    joinersNumber { PARALLEL_CONSUMERS }
                    bufferSize { 64 }

                    split {
                        val csvFile = File(filePath)
                        val records = parseCsvFile(csvFile)
                        records.mapIndexed { index, values ->
                            CsvRecord(fileName, index + 1, values)
                        }.asSequence()
                    }

                    exec {
                        val csvFolder = File(outputBase, "parallel_nested")
                            .resolve(fileName.removeSuffix(".csv"))
                        csvFolder.mkdirs()
                        val jsonFile = File(csvFolder, "row_${rowNum}.json")
                        jsonFile.writeText(gson.toJson(values))
                    }

                    join { _: CsvRecord -> }
                }

                join { joining: CsvFileInfo ->
                    processedFiles.add(joining.fileName)
                }
            }
        }

        val time = measureTimeMillis {
            runBlocking { proc.exec(ctx) }
        }

        val totalRecords = FILE_COUNT * RECORDS_PER_FILE
        println("=== Parallel NESTED subProcessors (CSV→JSON) ===")
        println("Files: $FILE_COUNT, Records: $totalRecords, Consumers: $PARALLEL_CONSUMERS")
        println("Time: ${time}ms")
        println("Processed files: ${ctx.processedFiles}")
        assertTrue(time > 0)
    }

    // ============================================
    // 4. Stress test: sequential vs parallel
    // ============================================
    @Test
    fun `stress test - CSV pure kotlin vs parallel`() {
        val csvDir = File(testDir, CSV_DIR)
        val files = csvDir.listFiles()!!.filter { it.extension == "csv" }

        // --- Pure Kotlin ---
        val timeSequential = measureTimeMillis {

            files.forEach { file ->
                val records = parseCsvFile(file)
                records.forEachIndexed { index, values ->
                    val record = CsvRecord(fileName = file.name, rowNum = index + 1, values = values)
                    saveRecordAsJson(record, File(getOutputDir(), "stress_pure"))
                }
            }
        }

        // --- Parallel ---
        val timeParallel = measureTimeMillis {
            val ctx = CsvTestContext(files = files)
            val proc = processor<CsvTestContext> {

                subProcessor<CsvFileInfo> {
                    joinersNumber { 1 }
                    bufferSize { -1 }

                    split {
                        files.map { CsvFileInfo(it.name, it.absolutePath) }.asSequence()
                    }

                    subProcessor<CsvRecord> {
                        coroutineContext { Dispatchers.Default }
                        joinersNumber { PARALLEL_CONSUMERS }
                        bufferSize { 128 }

                        split {
                            val csvFile = File(filePath)
                            val records = parseCsvFile(csvFile)
                            records.mapIndexed { index, values ->
                                CsvRecord(fileName, index + 1, values)
                            }.asSequence()
                        }

                        exec {
                            val csvFolder = File(getOutputDir(), "stress_par")
                                .resolve(fileName.removeSuffix(".csv"))
                            csvFolder.mkdirs()
                            val jsonFile = File(csvFolder, "row_${rowNum}.json")
                            jsonFile.writeText(gson.toJson(values))
                        }

                        join { _: CsvRecord -> }
                    }

                    join { joining: CsvFileInfo ->
                        processedFiles.add(joining.fileName)
                    }
                }
            }
            runBlocking { proc.exec(ctx) }
        }

        val totalRecords = FILE_COUNT * RECORDS_PER_FILE
        println("=== STRESS TEST CSV→JSON ($FILE_COUNT files, $totalRecords records) ===")
        println("Pure: ${timeSequential}ms")
        println("Parallel ($PARALLEL_CONSUMERS consumers): ${timeParallel}ms")
        if (timeParallel > 0) println("Speedup: ${timeSequential.toDouble() / timeParallel}x")
        assertTrue(timeSequential > 0)
        assertTrue(timeParallel > 0)
    }

    // ============================================
    // 4. Stress test: sequential vs parallel
    // ============================================
    @Test
    fun `stress test - CSV sequential vs parallel`() {
        val csvDir = File(testDir, CSV_DIR)
        val files = csvDir.listFiles()!!.filter { it.extension == "csv" }

        // --- Sequential ---
        val timeSequential = measureTimeMillis {
            val ctx = CsvTestContext(files = files)
            val proc = processor<CsvTestContext> {
                subProcessor<CsvFileInfo> {
                    joinersNumber { 1 }
                    bufferSize { -1 }

                    split {
                        files.map { CsvFileInfo(it.name, it.absolutePath) }.asSequence()
                    }

                    exec {
                        val csvFile = File(filePath)
                        val records = parseCsvFile(csvFile)
                        records.forEachIndexed { index, values ->
                            val record = CsvRecord(fileName, index + 1, values)
                            saveRecordAsJson(record, File(getOutputDir(), "stress_seq"))
                        }
                    }

                    join { joining: CsvFileInfo ->
                        processedFiles.add(joining.fileName)
                    }
                }
            }
            runBlocking { proc.exec(ctx) }
        }

        // --- Parallel ---
        val timeParallel = measureTimeMillis {
            val ctx = CsvTestContext(files = files)
            val proc = processor<CsvTestContext> {
                subProcessor<CsvFileInfo> {
                    joinersNumber { 1 }
                    bufferSize { -1 }

                    split {
                        files.map { CsvFileInfo(it.name, it.absolutePath) }.asSequence()
                    }

                    subProcessor<CsvRecord> {
                        coroutineContext { Dispatchers.Default }
                        joinersNumber { PARALLEL_CONSUMERS }
                        bufferSize { 128 }

                        split {
                            val csvFile = File(filePath)
                            val records = parseCsvFile(csvFile)
                            records.mapIndexed { index, values ->
                                CsvRecord(fileName, index + 1, values)
                            }.asSequence()
                        }

                        exec {
                            val csvFolder = File(getOutputDir(), "stress_par")
                                .resolve(fileName.removeSuffix(".csv"))
                            csvFolder.mkdirs()
                            val jsonFile = File(csvFolder, "row_${rowNum}.json")
                            jsonFile.writeText(gson.toJson(values))
                        }

                        join { _: CsvRecord -> }
                    }

                    join { joining: CsvFileInfo ->
                        processedFiles.add(joining.fileName)
                    }
                }
            }
            runBlocking { proc.exec(ctx) }
        }

        val totalRecords = FILE_COUNT * RECORDS_PER_FILE
        println("=== STRESS TEST CSV→JSON ($FILE_COUNT files, $totalRecords records) ===")
        println("Sequential: ${timeSequential}ms")
        println("Parallel ($PARALLEL_CONSUMERS consumers): ${timeParallel}ms")
        if (timeParallel > 0) println("Speedup: ${timeSequential.toDouble() / timeParallel}x")
        assertTrue(timeSequential > 0)
        assertTrue(timeParallel > 0)
    }
}
