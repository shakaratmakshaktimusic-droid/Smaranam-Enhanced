package com.example.assistant

import android.app.Application
import com.example.FreedomApplication
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.google.ai.edge.litertlm.Backend
import com.google.ai.edge.litertlm.Contents
import com.google.ai.edge.litertlm.Conversation
import com.google.ai.edge.litertlm.ConversationConfig
import com.google.ai.edge.litertlm.Engine
import com.google.ai.edge.litertlm.EngineConfig
import java.util.concurrent.Executors
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.cancel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class AssistantChatMessage(
    val id: Long,
    val isUser: Boolean,
    val text: String
)

data class LocalAssistantUiState(
    val modelInstalled: Boolean = false,
    val downloading: Boolean = false,
    val downloadProgress: Float = 0f,
    val loading: Boolean = false,
    val ready: Boolean = false,
    val busy: Boolean = false,
    val backendLabel: String = "",
    val messages: List<AssistantChatMessage> = emptyList(),
    val error: String? = null
)

class LocalAssistantViewModel(application: Application) : AndroidViewModel(application) {
    private val modelStore = LocalAssistantModelStore(application)
    private val executor = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "SmaranamLocalAssistant").apply { priority = Thread.NORM_PRIORITY - 1 }
    }
    private val modelDispatcher = executor.asCoroutineDispatcher()
    private val modelScope = CoroutineScope(SupervisorJob() + modelDispatcher)

    private var engine: Engine? = null
    private var conversation: Conversation? = null
    private var nextMessageId = 1L
    private val toolRouter = CompanionToolRouter()
    private val scriptureKnowledge = ScriptureKnowledgeEngine()
    private val memoryRepository = CompanionMemoryRepository(application)
    private val feedbackRepository = CompanionFeedbackRepository(application)
    private val internetResearchService = InternetResearchService()
    private val researchPageFetcher = ResearchPageFetcher()

    private val _state = MutableStateFlow(
        LocalAssistantUiState(modelInstalled = modelStore.isInstalled)
    )
    val state: StateFlow<LocalAssistantUiState> = _state.asStateFlow()

    fun downloadModel() {
        if (_state.value.downloading || _state.value.modelInstalled) return
        viewModelScope.launch {
            _state.update { it.copy(downloading = true, downloadProgress = 0f, error = null) }
            try {
                withContext(Dispatchers.IO) {
                    modelStore.download { downloaded, total ->
                        val fraction = if (total > 0L) {
                            (downloaded.toFloat() / total.toFloat()).coerceIn(0f, 1f)
                        } else 0f
                        _state.update { it.copy(downloadProgress = fraction) }
                    }
                }
                _state.update {
                    it.copy(
                        downloading = false,
                        modelInstalled = true,
                        downloadProgress = 1f
                    )
                }
                loadModel()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                _state.update {
                    it.copy(
                        downloading = false,
                        error = error.message ?: "Model download failed. Please try again."
                    )
                }
            }
        }
    }

    fun loadModel() {
        if (_state.value.loading || _state.value.ready) return
        if (!modelStore.isInstalled) {
            _state.update { it.copy(error = "Download the local model before starting the assistant.") }
            return
        }

        modelScope.launch {
            _state.update { it.copy(loading = true, error = null) }
            try {
                val initialized = initializeEngine(modelStore.modelFile.absolutePath)
                engine = initialized.first
                conversation = initialized.second
                _state.update {
                    it.copy(
                        modelInstalled = true,
                        loading = false,
                        ready = true,
                        backendLabel = initialized.third,
                        error = null
                    )
                }
            } catch (error: Exception) {
                _state.update {
                    it.copy(
                        loading = false,
                        ready = false,
                        error = error.message ?: "The local model could not be loaded."
                    )
                }
            }
        }
    }

    private fun initializeEngine(modelPath: String): Triple<Engine, Conversation, String> {
        val cachePath = getApplication<Application>().cacheDir.absolutePath
        var gpuFailure: Exception? = null

        try {
            val gpuEngine = Engine(
                EngineConfig(modelPath = modelPath, backend = Backend.GPU(), cacheDir = cachePath)
            )
            gpuEngine.initialize()
            val chat = gpuEngine.createConversation(
                ConversationConfig(systemInstruction = Contents.of(SYSTEM_INSTRUCTION))
            )
            return Triple(gpuEngine, chat, "GPU")
        } catch (error: Exception) {
            gpuFailure = error
        }

        try {
            val cpuEngine = Engine(
                EngineConfig(modelPath = modelPath, backend = Backend.CPU(), cacheDir = cachePath)
            )
            cpuEngine.initialize()
            val chat = cpuEngine.createConversation(
                ConversationConfig(systemInstruction = Contents.of(SYSTEM_INSTRUCTION))
            )
            return Triple(cpuEngine, chat, "CPU")
        } catch (cpuError: Exception) {
            throw IllegalStateException(
                "GPU and CPU initialization failed. GPU: ${gpuFailure?.message ?: "unavailable"}. CPU: ${cpuError.message ?: "unavailable"}.",
                cpuError
            )
        }
    }

    fun sendMessage(rawText: String) {
        val text = rawText.trim().take(MAX_USER_MESSAGE_CHARS)
        if (text.isBlank() || _state.value.busy) return

        val userMessage = AssistantChatMessage(nextMessageId++, true, text)
        val feedbackCommand = CompanionFeedbackCommandParser.parse(text)
        if (feedbackCommand != null) {
            val feedbackReply = when (feedbackCommand) {
                is CompanionFeedbackCommand.SetStyle -> {
                    feedbackRepository.setStyle(feedbackCommand.style)
                    "I'll use ${feedbackCommand.style.displayName.lowercase()} answers in future replies. This preference is stored locally."
                }
                is CompanionFeedbackCommand.RecordFeedback -> {
                    feedbackRepository.recordFeedback(feedbackCommand.helpful)
                    if (feedbackCommand.helpful) "Thank you. I recorded that feedback locally."
                    else "Thank you. I recorded that feedback locally; you can also tell me to be more concise or give more detail."
                }
                CompanionFeedbackCommand.ShowProfile -> feedbackRepository.formatProfile()
                CompanionFeedbackCommand.Reset -> {
                    feedbackRepository.reset()
                    "Local learning preferences and feedback counts have been reset."
                }
            }
            _state.update {
                it.copy(
                    error = null,
                    messages = it.messages + userMessage +
                        AssistantChatMessage(nextMessageId++, false, feedbackReply)
                )
            }
            return
        }

        val memoryCommand = CompanionMemoryCommandParser.parse(text)
        if (memoryCommand != null) {
            val memoryReply = when (memoryCommand) {
                is CompanionMemoryCommand.Remember -> when (val result = memoryRepository.remember(memoryCommand.text)) {
                    is CompanionMemorySaveResult.Saved ->
                        "Saved locally on this device: ${result.memory.text}\nYou can ask what I remember or say \"forget <topic>\" to remove it."
                    CompanionMemorySaveResult.Empty -> "Tell me what you'd like me to remember after the words 'remember that'."
                    CompanionMemorySaveResult.TooLong -> "That note is too long. Local memories are limited to ${CompanionMemoryRepository.MAX_MEMORY_CHARS} characters."
                    CompanionMemorySaveResult.SensitiveCredential -> "I won't store passwords, PINs, API keys, tokens or other credentials."
                }
                CompanionMemoryCommand.List -> {
                    val saved = memoryRepository.all().take(10)
                    if (saved.isEmpty()) "I don't have any user-approved local memories yet."
                    else "Your user-approved local memories:\n" + saved.mapIndexed { index, item -> "${index + 1}. ${item.text}" }.joinToString("\n")
                }
                CompanionMemoryCommand.ForgetAll -> {
                    memoryRepository.clearAll()
                    "All local companion memories have been cleared from this app."
                }
                is CompanionMemoryCommand.ForgetMatching -> {
                    val removed = memoryRepository.forgetMatching(memoryCommand.query)
                    if (removed == 0) "I couldn't find a matching local memory to remove."
                    else "Removed $removed matching local memory note(s)."
                }
            }
            _state.update {
                it.copy(
                    error = null,
                    messages = it.messages + userMessage +
                        AssistantChatMessage(nextMessageId++, false, memoryReply)
                )
            }
            return
        }

        val plan = toolRouter.plan(text)
        if (plan is CompanionPlan.UseCapability && plan.capability == CompanionCapability.INTERNET_RESEARCH) {
            val assistantId = nextMessageId++
            _state.update {
                it.copy(
                    busy = true,
                    error = null,
                    messages = it.messages + userMessage +
                        AssistantChatMessage(assistantId, false, "Searching the web for sources…")
                )
            }
            modelScope.launch {
                try {
                    val report = internetResearchService.search(text)
                    val inspectedPages = researchPageFetcher.inspect(report.results)
                    val answer = internetResearchService.formatResults(report, inspectedPages)
                    _state.update { current ->
                        current.copy(
                            messages = current.messages.map { message ->
                                if (message.id == assistantId) message.copy(text = answer) else message
                            }
                        )
                    }
                } catch (error: Exception) {
                    _state.update { current ->
                        current.copy(
                            messages = current.messages.map { message ->
                                if (message.id == assistantId) {
                                    message.copy(text = "I couldn't complete the web search. The provider may be unavailable or rate-limiting requests. I won't invent results.")
                                } else message
                            }
                        )
                    }
                } finally {
                    _state.update { it.copy(busy = false) }
                }
            }
            return
        }

        if (plan is CompanionPlan.UseCapability && plan.capability == CompanionCapability.SCRIPTURE_RETRIEVAL) {
            val verifiedAnswer = scriptureKnowledge.formatVerifiedResults(scriptureKnowledge.search(text))
            _state.update {
                it.copy(
                    error = null,
                    messages = it.messages + userMessage +
                        AssistantChatMessage(nextMessageId++, false, verifiedAnswer)
                )
            }
            return
        }

        if (plan is CompanionPlan.UseCapability) {
            val honestReply = when (plan.capability) {
                CompanionCapability.INTERNET_RESEARCH ->
                    "Online research is not connected yet, so I won't claim to have searched. I can answer from local knowledge or research can be added in a later milestone."
                CompanionCapability.SPECIALIST_AI ->
                    "The optional Gemini specialist is not connected yet. It will remain disabled until the Firebase project configuration is confirmed. No prompt was sent to a cloud AI; the local model remains the default."
                CompanionCapability.PROTECTION_EXPLANATION ->
                    "Protection-status explanations are not connected to this chat yet. Smaranam's deterministic protection system remains independent."
                else -> "That capability is not connected yet."
            }
            _state.update {
                it.copy(
                    error = null,
                    messages = it.messages + userMessage +
                        AssistantChatMessage(nextMessageId++, false, honestReply)
                )
            }
            return
        }

        if (!_state.value.ready) {
            _state.update {
                it.copy(
                    error = null,
                    messages = it.messages + userMessage +
                        AssistantChatMessage(
                            nextMessageId++,
                            false,
                            "General questions need the optional on-device language model. You can still use verified offline scripture lookup, explicit web research, and local memory/preferences without downloading that model."
                        )
                )
            }
            return
        }

        val assistantId = nextMessageId++
        _state.update {
            it.copy(
                busy = true,
                error = null,
                messages = it.messages + userMessage + AssistantChatMessage(assistantId, false, "")
            )
        }

        modelScope.launch {
            try {
                val activeConversation = checkNotNull(conversation) {
                    "The local assistant is not ready."
                }
                val sharedContext = (getApplication<Application>() as? FreedomApplication)
                    ?.container?.companionCore?.context?.value
                val localModel = object : LocalLanguageModel {
                    override val isReady: Boolean
                        get() = conversation != null

                    override suspend fun generate(prompt: String): String {
                        return buildString {
                            activeConversation.sendMessageAsync(prompt).collect { chunk ->
                                append(chunk.toString())
                            }
                        }
                    }
                }
                val intelligence = CompanionIntelligence(localModel)
                val response = intelligence.respond(
                    CompanionRequest(
                        message = text,
                        context = CompanionSafeContext(
                            activityCategory = sharedContext?.activityCategory
                                ?: CompanionActivityCategory.UNKNOWN,
                            screenInteractive = sharedContext?.screenInteractive,
                            focusSessionActive = sharedContext?.focusSessionActive,
                            relevantMemories = memoryRepository.findRelevant(text).map { it.text },
                            responseStylePreference = feedbackRepository.profile().responseStyle.instruction
                        )
                    )
                ).getOrThrow()
                _state.update { current ->
                    current.copy(
                        messages = current.messages.map { message ->
                            if (message.id == assistantId) message.copy(text = response.text)
                            else message
                        }
                    )
                }
            } catch (error: Exception) {
                _state.update {
                    it.copy(error = error.message ?: "The local model could not generate a reply.")
                }
            } finally {
                _state.update { it.copy(busy = false) }
            }
        }
    }

    fun clearConversation() {
        if (_state.value.busy || !_state.value.ready) return
        modelScope.launch {
            try {
                conversation?.close()
                conversation = engine?.createConversation(
                    ConversationConfig(systemInstruction = Contents.of(SYSTEM_INSTRUCTION))
                )
                _state.update { it.copy(messages = emptyList(), error = null) }
            } catch (error: Exception) {
                _state.update { it.copy(error = error.message ?: "Could not reset the conversation.") }
            }
        }
    }

    override fun onCleared() {
        modelScope.launch {
            try {
                conversation?.cancelProcess()
                conversation?.close()
                conversation = null
                engine?.close()
                engine = null
            } catch (_: Exception) {
                // Best-effort release; native resources are closed at most once.
            } finally {
                modelDispatcher.close()
                executor.shutdown()
                modelScope.cancel()
            }
        }
        super.onCleared()
    }

    companion object {
        private const val MAX_USER_MESSAGE_CHARS = 4_000
        private const val SYSTEM_INSTRUCTION = """
            You are Smaranam, a calm, respectful, concise on-device assistant.
            Answer from your actual knowledge. If you are unsure, say so clearly.
            Never invent quotations, citations, lecture titles, URLs, timestamps, or claims
            that you searched the internet. You do not have web access in this first local
            model milestone. Do not claim that you accessed current information.
            For questions about what a named speaker said, explain that a source lookup is
            needed before attributing a statement. Prefer clear, helpful answers.
        """
    }
}
