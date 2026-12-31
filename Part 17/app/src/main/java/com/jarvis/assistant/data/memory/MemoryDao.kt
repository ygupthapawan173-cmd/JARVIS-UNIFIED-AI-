package com.jarvis.assistant.data.memory

import androidx.room.*
import kotlinx.coroutines.flow.Flow

data class PromptMemoryRow(val category: String, val rawText: String)

@Dao
interface MemoryDao {

    @Query("SELECT * FROM memories ORDER BY timestamp DESC")
    fun getAllMemoriesFlow(): Flow<List<MemoryEntity>>

    @Query("SELECT * FROM memories ORDER BY timestamp DESC")
    suspend fun getAllMemories(): List<MemoryEntity>

    // The prompt only consumes the latest 40 rows and these two columns.
    @Query("SELECT category, rawText FROM memories ORDER BY timestamp DESC LIMIT 40")
    suspend fun getPromptMemories(): List<PromptMemoryRow>

    @Query("SELECT * FROM memories WHERE category = :category ORDER BY timestamp DESC")
    fun getMemoriesByCategoryFlow(category: String): Flow<List<MemoryEntity>>

    @Query("SELECT * FROM memories WHERE instr(lower(rawText), lower(:query)) > 0 OR instr(lower(`key`), lower(:query)) > 0 OR instr(lower(`value`), lower(:query)) > 0 ORDER BY timestamp DESC")
    fun searchMemoriesFlow(query: String): Flow<List<MemoryEntity>>

    @Query("SELECT * FROM memories WHERE instr(lower(rawText), lower(:query)) > 0 OR instr(lower(`key`), lower(:query)) > 0 OR instr(lower(`value`), lower(:query)) > 0 ORDER BY timestamp DESC")
    suspend fun searchMemories(query: String): List<MemoryEntity>

    @Query("SELECT category, rawText FROM memories WHERE instr(lower(rawText), lower(:query)) > 0 OR instr(lower(`key`), lower(:query)) > 0 OR instr(lower(`value`), lower(:query)) > 0 ORDER BY timestamp DESC LIMIT 20")
    suspend fun findRecent(query: String): List<PromptMemoryRow>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertMemory(memory: MemoryEntity): Long

    @Update
    suspend fun updateMemory(memory: MemoryEntity)

    @Delete
    suspend fun deleteMemory(memory: MemoryEntity)

    @Query("DELETE FROM memories WHERE id = :id")
    suspend fun deleteMemoryById(id: Long)

    @Query("DELETE FROM memories WHERE length(trim(:keyword)) > 0 AND (instr(lower(rawText), lower(:keyword)) > 0 OR instr(lower(`key`), lower(:keyword)) > 0 OR instr(lower(`value`), lower(:keyword)) > 0)")
    suspend fun deleteMemoriesByKeyword(keyword: String): Int

    @Query("DELETE FROM memories")
    suspend fun clearAllMemories()
}
