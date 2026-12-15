package com.example.data.db

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Upsert
import kotlinx.coroutines.flow.Flow

@Dao
interface ConversationDao {
    @Query("SELECT * FROM conversations WHERE (:includeArchived = 1 OR isArchived = 0) ORDER BY updatedAt DESC")
    fun observeConversations(includeArchived: Boolean = false): Flow<List<ConversationEntity>>

    @Query("SELECT * FROM conversations")
    suspend fun getAllSnapshot(): List<ConversationEntity>

    @Query("SELECT * FROM conversations WHERE title LIKE '%' || :query || '%' ORDER BY updatedAt DESC")
    fun searchConversations(query: String): Flow<List<ConversationEntity>>

    @Query("SELECT * FROM conversations WHERE id = :id LIMIT 1")
    suspend fun getById(id: String): ConversationEntity?

    @Upsert
    suspend fun upsert(conversation: ConversationEntity)

    @Query("DELETE FROM conversations WHERE id = :id")
    suspend fun deleteById(id: String)

    @Query("SELECT * FROM messages WHERE conversationId = :conversationId ORDER BY createdAt ASC")
    fun observeMessages(conversationId: String): Flow<List<MessageEntity>>

    @Query("SELECT * FROM messages WHERE conversationId = :conversationId ORDER BY createdAt ASC")
    suspend fun getMessagesSnapshot(conversationId: String): List<MessageEntity>

    @Upsert
    suspend fun upsertMessage(message: MessageEntity)

    @Query("DELETE FROM messages WHERE id = :messageId")
    suspend fun deleteMessageById(messageId: String)

    @Query("DELETE FROM messages WHERE conversationId = :conversationId")
    suspend fun deleteMessagesForConversation(conversationId: String)
}

@Dao
interface ProviderDao {
    @Query("SELECT * FROM provider_connections ORDER BY isDefault DESC, createdAt ASC")
    fun observeConnections(): Flow<List<ProviderConnectionEntity>>

    @Query("SELECT * FROM provider_connections")
    suspend fun getAllSnapshot(): List<ProviderConnectionEntity>

    @Query("SELECT * FROM provider_connections WHERE id = :id LIMIT 1")
    suspend fun getById(id: String): ProviderConnectionEntity?

    @Query("SELECT * FROM provider_connections WHERE isDefault = 1 LIMIT 1")
    suspend fun getDefault(): ProviderConnectionEntity?

    @Upsert
    suspend fun upsert(connection: ProviderConnectionEntity)

    @Query("UPDATE provider_connections SET isDefault = CASE WHEN id = :id THEN 1 ELSE 0 END")
    suspend fun setDefaultConnection(id: String)

    @Query("DELETE FROM provider_connections WHERE id = :id")
    suspend fun deleteById(id: String)
}

@Dao
interface ImageServiceDao {
    @Query("SELECT * FROM image_services ORDER BY isDefault DESC, createdAt ASC")
    fun observeImageServices(): Flow<List<ImageServiceEntity>>

    @Query("SELECT * FROM image_services ORDER BY isDefault DESC, createdAt ASC")
    suspend fun getAllSnapshot(): List<ImageServiceEntity>

    @Query("SELECT * FROM image_services WHERE id = :id LIMIT 1")
    suspend fun getById(id: String): ImageServiceEntity?

    @Query("SELECT * FROM image_services WHERE isDefault = 1 LIMIT 1")
    suspend fun getDefault(): ImageServiceEntity?

    @Upsert
    suspend fun upsert(service: ImageServiceEntity)

    @Query("UPDATE image_services SET isDefault = CASE WHEN id = :id THEN 1 ELSE 0 END")
    suspend fun setDefaultImageService(id: String)

    @Query("UPDATE image_services SET defaultModelId = :modelId WHERE id = :id")
    suspend fun updateDefaultModel(id: String, modelId: String)

    @Query("DELETE FROM image_services WHERE id = :id")
    suspend fun deleteById(id: String)
}

@Dao
interface TaskDao {
    @Query("SELECT * FROM tasks ORDER BY updatedAt DESC")
    fun observeTasks(): Flow<List<TaskEntity>>

    @Query(
        """
        SELECT * FROM tasks 
        WHERE currentState IN ('CREATED','ANALYZING','DISCOVERING','PLANNING','WAITING_FOR_PERMISSION','EXECUTING','VERIFYING','RETRYING','WAITING_FOR_USER','WAITING_FOR_NETWORK','WAITING_FOR_QUOTA')
           OR (currentState = 'FAILED' AND checkpointJson IS NOT NULL AND checkpointJson != '')
        ORDER BY updatedAt DESC
        """
    )
    suspend fun getIncompleteTasks(): List<TaskEntity>

    @Query(
        """
        SELECT * FROM tasks
        WHERE conversationId = :conversationId
          AND (
              currentState IN ('WAITING_FOR_NETWORK','WAITING_FOR_QUOTA','WAITING_FOR_USER','RETRYING','EXECUTING','PLANNING')
              OR (currentState IN ('FAILED','PARTIALLY_COMPLETED','CANCELLED') AND checkpointJson IS NOT NULL AND checkpointJson != '')
          )
        ORDER BY updatedAt DESC
        LIMIT 1
        """
    )
    suspend fun getLatestRecoverableTaskForConversation(conversationId: String): TaskEntity?

    @Query("SELECT * FROM tasks WHERE id = :taskId LIMIT 1")
    suspend fun getTaskById(taskId: String): TaskEntity?

    @Upsert
    suspend fun upsertTask(task: TaskEntity)

    @Query("SELECT * FROM task_steps WHERE taskId = :taskId ORDER BY stepOrder ASC")
    fun observeStepsForTask(taskId: String): Flow<List<TaskStepEntity>>

    @Query("SELECT * FROM task_steps ORDER BY stepOrder ASC")
    fun observeAllSteps(): Flow<List<TaskStepEntity>>

    @Query("SELECT * FROM task_steps WHERE taskId = :taskId ORDER BY stepOrder ASC")
    suspend fun getStepsSnapshot(taskId: String): List<TaskStepEntity>

    @Query("SELECT * FROM task_steps WHERE id = :stepId LIMIT 1")
    suspend fun getStepById(stepId: String): TaskStepEntity?

    @Upsert
    suspend fun upsertStep(step: TaskStepEntity)
}

@Dao
interface MemoryDao {
    @Query("SELECT * FROM memories ORDER BY updatedAt DESC")
    fun observeAllMemories(): Flow<List<MemoryEntity>>

    @Query("SELECT * FROM memories WHERE tier = :tier ORDER BY updatedAt DESC")
    fun observeByTier(tier: String): Flow<List<MemoryEntity>>

    @Query("SELECT * FROM memories WHERE memoryKey LIKE '%' || :query || '%' OR memoryValue LIKE '%' || :query || '%' OR tags LIKE '%' || :query || '%' ORDER BY updatedAt DESC")
    suspend fun search(query: String): List<MemoryEntity>

    @Query("SELECT * FROM memories WHERE (tier = 'LONG_TERM' OR conversationId = :conversationId OR conversationId IS NULL) AND (memoryKey LIKE '%' || :query || '%' OR memoryValue LIKE '%' || :query || '%' OR tags LIKE '%' || :query || '%') ORDER BY updatedAt DESC")
    suspend fun searchScoped(query: String, conversationId: String): List<MemoryEntity>

    @Query("SELECT * FROM memories WHERE tier = :tier ORDER BY updatedAt DESC LIMIT :limit")
    suspend fun getRecentByTier(tier: String, limit: Int = 20): List<MemoryEntity>

    @Query("SELECT * FROM memories WHERE conversationId = :conversationId AND tier != 'LONG_TERM' ORDER BY updatedAt DESC LIMIT :limit")
    suspend fun getRecentForConversation(conversationId: String, limit: Int = 15): List<MemoryEntity>

    @Query("SELECT * FROM memories WHERE tier = :tier AND LOWER(memoryKey) = LOWER(:memoryKey) LIMIT 1")
    suspend fun getByTierAndKey(tier: String, memoryKey: String): MemoryEntity?

    @Upsert
    suspend fun upsert(memory: MemoryEntity)

    @Query("DELETE FROM memories WHERE id = :id")
    suspend fun deleteById(id: String)

    @Query("DELETE FROM memories WHERE tier = :tier")
    suspend fun clearTier(tier: String)

    @Query("DELETE FROM memories WHERE conversationId = :conversationId AND tier != 'LONG_TERM'")
    suspend fun deleteForConversation(conversationId: String)
}

@Dao
interface GovernanceDao {
    @Query("SELECT * FROM audit_logs ORDER BY timestamp DESC LIMIT 200")
    fun observeAuditLogs(): Flow<List<AuditLogEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertAuditLog(log: AuditLogEntity)

    @Query("SELECT * FROM usage_ledger ORDER BY timestamp DESC LIMIT 300")
    fun observeUsageLedger(): Flow<List<UsageLedgerEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertUsage(entry: UsageLedgerEntity)

    @Query("SELECT * FROM granted_folders ORDER BY grantedAt DESC")
    fun observeGrantedFolders(): Flow<List<GrantedFolderEntity>>

    @Query("SELECT * FROM granted_folders")
    suspend fun getGrantedFoldersSnapshot(): List<GrantedFolderEntity>

    @Upsert
    suspend fun upsertGrantedFolder(folder: GrantedFolderEntity)

    @Query("DELETE FROM granted_folders WHERE id = :id")
    suspend fun deleteGrantedFolder(id: String)

    @Query("SELECT * FROM research_cache WHERE cacheKey = :key AND expiresAt > :now LIMIT 1")
    suspend fun getValidCache(key: String, now: Long = System.currentTimeMillis()): ResearchCacheEntity?

    @Upsert
    suspend fun putCache(cache: ResearchCacheEntity)

    @Query("DELETE FROM research_cache")
    suspend fun clearResearchCache()

    @Query("SELECT * FROM scheduled_tasks ORDER BY triggerAtMs ASC")
    fun observeScheduledTasks(): Flow<List<ScheduledTaskEntity>>

    @Upsert
    suspend fun upsertScheduledTask(task: ScheduledTaskEntity)

    @Query("UPDATE scheduled_tasks SET status = :status WHERE id = :id")
    suspend fun updateScheduledTaskStatus(id: String, status: String)
}
