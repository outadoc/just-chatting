package fr.outadoc.justchatting.feature.chat.presentation

import androidx.compose.runtime.Immutable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import fr.outadoc.justchatting.feature.chat.domain.ChatRepository
import fr.outadoc.justchatting.feature.chat.domain.model.ChatListItem
import fr.outadoc.justchatting.feature.chat.domain.model.Chatter
import fr.outadoc.justchatting.feature.chat.domain.model.ConnectionStatus
import fr.outadoc.justchatting.feature.chat.domain.model.PinnedMessage
import fr.outadoc.justchatting.feature.chat.domain.model.Poll
import fr.outadoc.justchatting.feature.chat.domain.model.Prediction
import fr.outadoc.justchatting.feature.chat.domain.model.Raid
import fr.outadoc.justchatting.feature.chat.domain.model.SharedChatSession
import fr.outadoc.justchatting.feature.chat.domain.model.TwitchBadge
import fr.outadoc.justchatting.feature.emotes.domain.GetRecentEmotesUseCase
import fr.outadoc.justchatting.feature.emotes.domain.model.Emote
import fr.outadoc.justchatting.feature.emotes.domain.model.EmoteSetItem
import fr.outadoc.justchatting.feature.preferences.domain.AuthRepository
import fr.outadoc.justchatting.feature.preferences.domain.model.AppPreferences
import fr.outadoc.justchatting.feature.preferences.domain.model.AppUser
import fr.outadoc.justchatting.feature.pronouns.domain.PronounsRepository
import fr.outadoc.justchatting.feature.pronouns.domain.model.Pronoun
import fr.outadoc.justchatting.feature.shared.domain.TwitchRepository
import fr.outadoc.justchatting.feature.shared.domain.model.User
import fr.outadoc.justchatting.feature.timeline.domain.model.Stream
import fr.outadoc.justchatting.feature.timeline.domain.model.StreamCategory
import fr.outadoc.justchatting.shared.internal.Res
import fr.outadoc.justchatting.shared.internal.chat_header_recent
import fr.outadoc.justchatting.utils.core.DispatchersProvider
import fr.outadoc.justchatting.utils.core.flatListOf
import fr.outadoc.justchatting.utils.logging.logError
import fr.outadoc.justchatting.utils.resources.desc
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.ImmutableMap
import kotlinx.collections.immutable.PersistentList
import kotlinx.collections.immutable.PersistentMap
import kotlinx.collections.immutable.PersistentSet
import kotlinx.collections.immutable.persistentHashSetOf
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.persistentMapOf
import kotlinx.collections.immutable.toImmutableList
import kotlinx.collections.immutable.toImmutableMap
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineName
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.cancel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.distinctUntilChangedBy
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.filterIsInstance
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapConcat
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.mapNotNull
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.plus
import kotlinx.coroutines.withContext
import kotlin.concurrent.Volatile
import kotlin.time.Clock
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

// How long to wait after the user stops typing before refreshing autocomplete suggestions.
private val AUTOCOMPLETE_TYPING_DEBOUNCE = 300.milliseconds

// How long to keep showing the same autocomplete suggestions after the user taps one,
// so that tapping the same emote/chatter repeatedly inserts it multiple times in a row.
private val AUTOCOMPLETE_SELECTION_HOLD = 1.seconds

@OptIn(ExperimentalCoroutinesApi::class, FlowPreview::class)
public class ChatViewModel internal constructor(
    private val clock: Clock,
    private val twitchRepository: TwitchRepository,
    private val getRecentEmotes: GetRecentEmotesUseCase,
    private val chatRepository: ChatRepository,
    private val authRepository: AuthRepository,
    private val filterAutocompleteItemsUseCase: FilterAutocompleteItemsUseCase,
    private val pronounsRepository: PronounsRepository,
    private val createShortcutForChannel: CreateShortcutForChannelUseCase,
    private val chatEventViewMapper: ChatEventViewMapper,
    private val loadEmotesAndBadges: LoadEmotesAndBadgesUseCase,
    private val submitMessage: SubmitMessageUseCase,
    private val dispatchersProvider: DispatchersProvider,
) : ViewModel() {
    private val defaultScope = viewModelScope + CoroutineName("defaultScope")

    private val reducer = ChatStateReducer()

    internal sealed class Action {
        data class AddMessages(
            val messages: List<ChatListItem.Message>,
        ) : Action()

        data class ChangeRecentEmotes(
            val recentEmotes: List<Emote>,
        ) : Action()

        data class ChangeRoomState(
            val delta: ChatListItem.RoomStateDelta,
        ) : Action()

        data class ChangeConnectionStatus(
            val connectionStatus: ConnectionStatus,
        ) : Action()

        data class ChangeUserState(
            val userState: ChatListItem.UserState,
        ) : Action()

        data class RemoveContent(
            val removedContent: ChatListItem.RemoveContent,
        ) : Action()

        data class UpdatePoll(
            val poll: Poll,
        ) : Action()

        data class UpdatePrediction(
            val prediction: Prediction,
        ) : Action()

        data class UpdateRaidAnnouncement(
            val raid: Raid?,
        ) : Action()

        data class UpdateRaidTargetProfileImage(
            val targetId: String,
            val profileImageUrl: String,
        ) : Action()

        data class UpdatePinnedMessage(
            val pinnedMessage: PinnedMessage?,
        ) : Action()

        data class AddRichEmbed(
            val richEmbed: ChatListItem.RichEmbed,
        ) : Action()

        data class UpdateStreamMetadata(
            val viewerCount: Long? = null,
            val streamTitle: String? = null,
            val streamCategory: StreamCategory? = null,
        ) : Action()

        data class UpdateEmotes(
            val pickableEmotes: PersistentList<EmoteSetItem>,
            val globalBadges: PersistentList<TwitchBadge>?,
            val channelBadges: PersistentList<TwitchBadge>?,
            val cheerEmotes: PersistentMap<String, Emote>?,
        ) : Action()

        data class LoadChat(
            val userId: String,
            val appUser: AppUser.LoggedIn,
            val maxAdapterCount: Int,
        ) : Action()

        data class UpdateChatterPronouns(
            val pronouns: Map<Chatter, Pronoun?>,
        ) : Action()

        data class UpdateSharedChatSession(
            val session: SharedChatSession?,
        ) : Action()

        data class UpdateSourceChannels(
            val users: List<User>,
        ) : Action()

        data class UpdateSourceChannelBadges(
            val badges: Map<String, List<TwitchBadge>>,
        ) : Action()

        data class UpdateStreamDetails(
            val stream: Stream?,
        ) : Action()

        data class ShowMessageActions(
            val message: ChatListItem.Message?,
        ) : Action()

        data class UpdateStreamInfoVisibility(
            val isVisible: Boolean,
        ) : Action()

        data class UpdateUser(
            val user: User,
        ) : Action()

        data class ReportError(
            val throwable: Throwable,
        ) : Action()
    }

    @Immutable
    public sealed class State {
        public data object Initial : State()

        public data class Loading(
            val userId: String,
            val appUser: AppUser.LoggedIn,
            val maxAdapterCount: Int,
        ) : State()

        public data class Failed(
            val throwable: Throwable,
        ) : State()

        public data class Chatting(
            val user: User,
            val appUser: AppUser.LoggedIn,
            val stream: Stream? = null,
            val channelBadges: PersistentList<TwitchBadge> = persistentListOf(),
            val chatMessages: PersistentList<ChatListItem.Message> = persistentListOf(),
            val chatters: PersistentSet<Chatter> = persistentHashSetOf(),
            val pronouns: PersistentMap<Chatter, Pronoun?> = persistentMapOf(),
            val sourceRoomIds: PersistentSet<String> = persistentHashSetOf(),
            val sharedChatSession: SharedChatSession? = null,
            val sourceChannels: PersistentMap<String, User> = persistentMapOf(),
            val sourceChannelBadges: PersistentMap<String, PersistentList<TwitchBadge>> = persistentMapOf(),
            val cheerEmotes: PersistentMap<String, Emote> = persistentMapOf(),
            val globalBadges: PersistentList<TwitchBadge> = persistentListOf(),
            val lastSentMessageInstant: Instant? = null,
            val pickableEmotes: ImmutableList<EmoteSetItem> = persistentListOf(),
            val richEmbeds: PersistentMap<String, ChatListItem.RichEmbed> = persistentMapOf(),
            val recentEmotes: List<Emote> = emptyList(),
            val userState: ChatListItem.UserState = ChatListItem.UserState(),
            val roomState: RoomState = RoomState(),
            val ongoingEvents: OngoingEvents = OngoingEvents(),
            val removedContent: PersistentList<ChatListItem.RemoveContent> = persistentListOf(),
            val connectionStatus: ConnectionStatus = ConnectionStatus(),
            val maxAdapterCount: Int,
            val isStreamInfoVisible: Boolean = false,
            val selectedMessageForActions: ChatListItem.Message? = null,
        ) : State() {
            val allEmotesMap: ImmutableMap<String, Emote>
                get() = AllEmotesMapCache.getOrCompute(pickableEmotes)

            val pickableEmotesWithRecent: ImmutableList<EmoteSetItem>
                get() =
                    flatListOf(
                        EmoteSetItem.Header(
                            title = Res.string.chat_header_recent.desc(),
                            source = null,
                        ),
                        recentEmotes
                            .filter { recentEmote -> recentEmote.name in allEmotesMap }
                            .map { recentEmote -> EmoteSetItem.Emote(recentEmote) },
                    ).plus(pickableEmotes)
                        .toImmutableList()

            val messagePostConstraint: MessagePostConstraint?
                get() =
                    lastSentMessageInstant?.let {
                        if (!roomState.slowModeDuration.isPositive()) {
                            null
                        } else {
                            MessagePostConstraint(
                                lastMessageSentAt = it,
                                slowModeDuration = roomState.slowModeDuration,
                            )
                        }
                    }
        }
    }

    internal sealed class InputAction {
        data class AppendChatter(
            val chatter: Chatter,
            val autocomplete: Boolean,
        ) : InputAction()

        data class AppendEmote(
            val emote: Emote,
            val autocomplete: Boolean,
        ) : InputAction()

        data class ChangeMessageInput(
            val message: String,
            val selectionRange: IntRange,
        ) : InputAction()

        data object ReplaceInputWithLastSentMessage : InputAction()

        data class ReplyToMessage(
            val chatListItem: ChatListItem.Message? = null,
        ) : InputAction()

        data class UpdateAutoCompleteItems(
            val items: ImmutableList<AutoCompleteItem>,
        ) : InputAction()

        data class ClearAfterSubmit(
            val sentMessage: String,
        ) : InputAction()
    }

    @Immutable
    public data class InputState(
        val message: String = "",
        val selectionRange: IntRange = 0..0,
        val replyingTo: ChatListItem.Message? = null,
        val lastSentMessage: String? = null,
        val autoCompleteItems: ImmutableList<AutoCompleteItem> = persistentListOf(),
        val lastChangeWasAutoCompleteSelection: Boolean = false,
    ) {
        val canReuseLastMessage: Boolean
            get() = message.isBlank() && lastSentMessage.isNullOrBlank().not()
    }

    private val _state = MutableStateFlow<State>(State.Initial)
    public val state: StateFlow<State> = _state.asStateFlow()

    private val _inputState = MutableStateFlow(InputState())
    public val inputState: StateFlow<InputState> = _inputState.asStateFlow()

    private fun dispatch(action: Action) {
        _state.update { current -> reducer.reduce(action, current) }
    }

    private fun dispatchInput(action: InputAction) {
        _inputState.update { current -> reducer.reduce(action, current) }
    }

    @Volatile
    private var currentSession: ChatSession? = null

    public fun loadChat(userId: String) {
        defaultScope.launch {
            try {
                val appUser = authRepository.currentUser.first() as? AppUser.LoggedIn
                if (appUser == null) {
                    logError<ChatViewModel> { "Cannot load chat: no logged-in user" }
                    dispatch(
                        Action.ReportError(
                            IllegalStateException("Cannot load chat: no logged-in user"),
                        ),
                    )
                    return@launch
                }

                if (currentSession?.channelId == userId) return@launch

                currentSession?.cancel()

                val session =
                    ChatSession(
                        channelId = userId,
                        appUser = appUser,
                    )
                currentSession = session

                // Reset the state before the session pipelines start observing it, so
                // they can never see the previous channel's state.
                dispatch(
                    Action.LoadChat(
                        userId = userId,
                        appUser = appUser,
                        maxAdapterCount = AppPreferences.Defaults.ChatBufferLimit,
                    ),
                )

                // A reply target from the previous channel would be sent to the wrong chat.
                dispatchInput(InputAction.ReplyToMessage(chatListItem = null))

                session.start()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                logError<ChatViewModel>(e) { "Failed to load chat" }
                dispatch(Action.ReportError(e))
            }
        }
    }

    public fun onShowMessageActions(message: ChatListItem.Message) {
        dispatch(Action.ShowMessageActions(message = message))
    }

    public fun onDismissMessageActions() {
        dispatch(Action.ShowMessageActions(message = null))
    }

    public fun onShowStreamInfo() {
        dispatch(Action.UpdateStreamInfoVisibility(isVisible = true))
    }

    public fun onDismissStreamInfo() {
        dispatch(Action.UpdateStreamInfoVisibility(isVisible = false))
    }

    public fun onReplyToMessage(entry: ChatListItem.Message?) {
        dispatchInput(InputAction.ReplyToMessage(entry))
    }

    public fun onMessageInputChanged(
        message: String,
        selectionRange: IntRange,
    ) {
        dispatchInput(
            InputAction.ChangeMessageInput(
                message = message,
                selectionRange = selectionRange,
            ),
        )
    }

    public fun onReuseLastMessageClicked() {
        dispatchInput(InputAction.ReplaceInputWithLastSentMessage)
    }

    public fun onTriggerAutoComplete() {
        when (val firstItem = inputState.value.autoCompleteItems.firstOrNull()) {
            is AutoCompleteItem.Emote -> {
                dispatchInput(
                    InputAction.AppendEmote(emote = firstItem.emote, autocomplete = true),
                )
            }

            is AutoCompleteItem.User -> {
                dispatchInput(
                    InputAction.AppendChatter(chatter = firstItem.chatter, autocomplete = true),
                )
            }

            null -> {}
        }
    }

    public fun appendEmote(
        emote: Emote,
        autocomplete: Boolean,
    ) {
        dispatchInput(InputAction.AppendEmote(emote, autocomplete))
    }

    public fun appendChatter(
        chatter: Chatter,
        autocomplete: Boolean,
    ) {
        dispatchInput(InputAction.AppendChatter(chatter, autocomplete))
    }

    public fun submit(
        screenDensity: Float,
        isDarkTheme: Boolean,
    ) {
        val currentInputState = inputState.value
        if (currentInputState.message.isEmpty()) return

        val chatState = state.value as? State.Chatting ?: return

        dispatchInput(InputAction.ClearAfterSubmit(sentMessage = currentInputState.message))

        defaultScope.launch {
            try {
                val errorAction =
                    submitMessage(
                        channelUserId = chatState.user.id,
                        message = currentInputState.message,
                        inReplyToMessageId = currentInputState.replyingTo?.body?.messageId,
                        appUser = chatState.appUser,
                        allEmotesMap = chatState.allEmotesMap,
                        screenDensity = screenDensity,
                        isDarkTheme = isDarkTheme,
                    )

                if (errorAction != null) {
                    dispatch(errorAction)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                logError<ChatViewModel>(e) { "Failed to submit message" }
            }
        }
    }

    /**
     * Owns everything scoped to a single channel: the chat connection and the
     * effect pipelines feeding channel data into the state. Cancelling the session
     * tears all of it down atomically, and a cancelled session can no longer
     * dispatch into the state, so a channel switch cannot leak stale data.
     */
    private inner class ChatSession(
        val channelId: String,
        val appUser: AppUser.LoggedIn,
    ) {
        /**
         * Emits when EventSub tells us the channel just went live.
         */
        private val streamWentLive = MutableSharedFlow<Unit>(extraBufferCapacity = 1)

        private val scope =
            CoroutineScope(
                viewModelScope.coroutineContext +
                    SupervisorJob(parent = viewModelScope.coroutineContext.job) +
                    CoroutineName("ChatSession-$channelId"),
            )

        fun cancel() {
            scope.cancel()
        }

        private fun dispatchIfCurrent(action: Action) {
            if (currentSession === this) {
                dispatch(action)
            }
        }

        private fun dispatchInputIfCurrent(action: InputAction) {
            if (currentSession === this) {
                dispatchInput(action)
            }
        }

        /**
         * Helix can take a while to list a stream after EventSub reports it as live,
         * so retry a few times until it shows up.
         */
        private fun getStreamAfterGoingLive(userId: String): Flow<Result<Stream>> =
            flow {
                repeat(STREAM_REFRESH_ATTEMPTS) {
                    delay(STREAM_REFRESH_INTERVAL)
                    val result = twitchRepository.getStreamByUserId(userId = userId).first()
                    emit(result)
                    if (result.isSuccess) return@flow
                }
            }

        fun start() {
            scope.launch {
                try {
                    twitchRepository.markChannelAsVisited(
                        userId = channelId,
                        visitedAt = clock.now(),
                    )
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    logError<ChatViewModel>(e) { "Failed to mark channel as visited" }
                }
            }

            scope.launch {
                twitchRepository
                    .getUserById(channelId)
                    .onEach { result ->
                        result
                            .onSuccess { user ->
                                createShortcutForChannel(user)
                                dispatchIfCurrent(Action.UpdateUser(user))
                            }.onFailure { exception ->
                                logError<ChatViewModel>(exception) { "Failed to load user" }
                            }
                    }.catch { e ->
                        logError<ChatViewModel>(e) { "User loading pipeline failed" }
                        dispatchIfCurrent(Action.ReportError(e))
                    }.collect()
            }

            state
                .filterIsInstance<State.Chatting>()
                .map { state -> state.user.id }
                .distinctUntilChanged()
                .flatMapLatest { userId ->
                    merge(
                        twitchRepository.getStreamByUserId(userId = userId),
                        streamWentLive.flatMapLatest { getStreamAfterGoingLive(userId = userId) },
                    )
                }.onEach { result ->
                    result
                        .onSuccess { stream ->
                            dispatchIfCurrent(Action.UpdateStreamDetails(stream))
                        }.onFailure { exception ->
                            logError<ChatViewModel>(exception) { "Failed to load stream details for user" }
                        }
                }.catch { e -> logError<ChatViewModel>(e) { "Stream details pipeline failed" } }
                .launchIn(scope)

            // Load the shared chat session once we're chatting (the reducer would drop it
            // before that). While we don't know of any session, a message relayed from a channel
            // we haven't seen yet hints that we missed one starting, so load it again then.
            state
                .filterIsInstance<State.Chatting>()
                .filter { state -> state.user.id == channelId }
                .map { state ->
                    if (state.sharedChatSession == null) {
                        state.sourceRoomIds - state.user.id
                    } else {
                        null
                    }
                }.filterNotNull()
                .distinctUntilChanged()
                .mapLatest {
                    twitchRepository
                        .getSharedChatSession(channelId)
                        .onSuccess { session ->
                            dispatchIfCurrent(Action.UpdateSharedChatSession(session))
                        }.onFailure { exception ->
                            logError<ChatViewModel>(exception) { "Failed to load shared chat session" }
                        }
                }.catch { e -> logError<ChatViewModel>(e) { "Shared chat session pipeline failed" } }
                .launchIn(scope)

            state
                .filterIsInstance<State.Chatting>()
                .map { state -> state.user }
                .filter { user -> user.id == channelId }
                .distinctUntilChangedBy { user -> user.id }
                .flatMapLatest { user ->
                    merge(
                        chatRepository
                            .getChatEventFlow(user, appUser)
                            .flatMapConcat { event ->
                                chatEventViewMapper.map(event).asFlow()
                            }.mapNotNull { event ->
                                when (event) {
                                    is ChatListItem.Message -> {
                                        Action.AddMessages(listOf(event))
                                    }

                                    is ChatListItem.RoomStateDelta -> {
                                        Action.ChangeRoomState(event)
                                    }

                                    is ChatListItem.UserState -> {
                                        Action.ChangeUserState(event)
                                    }

                                    is ChatListItem.RemoveContent -> {
                                        Action.RemoveContent(event)
                                    }

                                    is ChatListItem.PollUpdate -> {
                                        Action.UpdatePoll(event.poll)
                                    }

                                    is ChatListItem.PredictionUpdate -> {
                                        Action.UpdatePrediction(event.prediction)
                                    }

                                    is ChatListItem.BroadcastSettingsUpdate -> {
                                        Action.UpdateStreamMetadata(
                                            streamTitle = event.streamTitle,
                                            streamCategory = event.streamCategory,
                                        )
                                    }

                                    is ChatListItem.ViewerCountUpdate -> {
                                        Action.UpdateStreamMetadata(
                                            viewerCount = event.viewerCount,
                                        )
                                    }

                                    is ChatListItem.SharedChatSessionUpdate -> {
                                        Action.UpdateSharedChatSession(event.session)
                                    }

                                    is ChatListItem.StreamStatusUpdate -> {
                                        if (event.isLive) {
                                            streamWentLive.tryEmit(Unit)
                                            null
                                        } else {
                                            Action.UpdateStreamDetails(stream = null)
                                        }
                                    }

                                    is ChatListItem.RichEmbed -> {
                                        Action.AddRichEmbed(event)
                                    }

                                    is ChatListItem.RaidUpdate -> {
                                        Action.UpdateRaidAnnouncement(
                                            raid = event.raid,
                                        )
                                    }

                                    is ChatListItem.PinnedMessageUpdate -> {
                                        Action.UpdatePinnedMessage(
                                            pinnedMessage = event.pinnedMessage,
                                        )
                                    }
                                }
                            },
                        chatRepository
                            .getConnectionStatusFlow(user, appUser)
                            .map { status -> Action.ChangeConnectionStatus(status) },
                    )
                }.onEach { action -> dispatchIfCurrent(action) }
                .catch { e ->
                    logError<ChatViewModel>(e) { "Chat connection pipeline failed" }
                    dispatchIfCurrent(Action.ReportError(e))
                }.launchIn(scope)

            state
                .filterIsInstance<State.Chatting>()
                .map { state ->
                    Pair(
                        state.user.displayName,
                        state.userState.emoteSets,
                    )
                }.distinctUntilChanged()
                .mapLatest { (channelName, emoteSets) ->
                    try {
                        withContext(dispatchersProvider.io) {
                            loadEmotesAndBadges(
                                channelId = channelId,
                                channelName = channelName,
                                emoteSets = emoteSets,
                            )
                        }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        logError<ChatViewModel>(e) { "Failed to load emotes and badges" }
                        null
                    }
                }.filterNotNull()
                .onEach { action -> dispatchIfCurrent(action) }
                .catch { e -> logError<ChatViewModel>(e) { "Emotes and badges pipeline failed" } }
                .launchIn(scope)

            state
                .filterIsInstance<State.Chatting>()
                .map { state -> state.pickableEmotes }
                .distinctUntilChanged()
                .flatMapLatest { pickableEmotes ->
                    val allEmotesMap = buildAllEmotesMap(pickableEmotes)
                    getRecentEmotes()
                        .map { recentEmotes ->
                            Pair(
                                recentEmotes,
                                allEmotesMap,
                            )
                        }
                }.distinctUntilChanged()
                .onEach { (recentEmotes, allEmotesMap) ->
                    val action =
                        Action.ChangeRecentEmotes(
                            recentEmotes =
                                recentEmotes
                                    .mapNotNull { recentEmote -> allEmotesMap[recentEmote.name] },
                        )

                    dispatchIfCurrent(action)
                }.catch { e -> logError<ChatViewModel>(e) { "Recent emotes pipeline failed" } }
                .launchIn(scope)

            state
                .filterIsInstance<State.Chatting>()
                .map { state -> state.chatters - state.pronouns.keys }
                .distinctUntilChanged()
                .debounce(3.seconds)
                .map { chatters -> pronounsRepository.fillPronounsFor(chatters) }
                .onEach { pronouns -> dispatchIfCurrent(Action.UpdateChatterPronouns(pronouns)) }
                .catch { e -> logError<ChatViewModel>(e) { "Pronouns pipeline failed" } }
                .launchIn(scope)

            state
                .filterIsInstance<State.Chatting>()
                .map { state -> state.sourceRoomIds }
                .filter { roomIds -> roomIds.isNotEmpty() }
                .distinctUntilChanged()
                .debounce(1.seconds)
                .flatMapLatest { roomIds ->
                    twitchRepository.getUsersById(ids = roomIds.toList())
                }.onEach { result ->
                    result
                        .onSuccess { users ->
                            dispatchIfCurrent(Action.UpdateSourceChannels(users))
                        }.onFailure { exception ->
                            logError<ChatViewModel>(exception) { "Failed to load shared chat source channels" }
                        }
                }.catch { e -> logError<ChatViewModel>(e) { "Source channels pipeline failed" } }
                .launchIn(scope)

            // EventSub raid events don't carry the target's profile picture,
            // so look it up separately once we know who the raid is going to.
            state
                .filterIsInstance<State.Chatting>()
                .map { state ->
                    state.ongoingEvents.outgoingRaid
                        ?.takeIf { raid -> raid.targetProfileImageUrl == null }
                        ?.targetId
                }.distinctUntilChanged()
                .filterNotNull()
                .flatMapLatest { targetId ->
                    twitchRepository.getUserById(targetId)
                }.onEach { result ->
                    result
                        .onSuccess { user ->
                            if (user.profileImageUrl.isNotBlank()) {
                                dispatchIfCurrent(
                                    Action.UpdateRaidTargetProfileImage(
                                        targetId = user.id,
                                        profileImageUrl = user.profileImageUrl,
                                    ),
                                )
                            }
                        }.onFailure { exception ->
                            logError<ChatViewModel>(exception) { "Failed to load raid target" }
                        }
                }.catch { e -> logError<ChatViewModel>(e) { "Raid target pipeline failed" } }
                .launchIn(scope)

            state
                .filterIsInstance<State.Chatting>()
                .map { state -> state.sourceRoomIds - state.sourceChannelBadges.keys - state.user.id }
                .filter { newIds -> newIds.isNotEmpty() }
                .distinctUntilChanged()
                .debounce(1.seconds)
                .map { newIds ->
                    coroutineScope {
                        newIds
                            .map { id -> async { id to twitchRepository.getChannelBadges(id) } }
                            .awaitAll()
                            .mapNotNull { (id, result) ->
                                result.getOrNull()?.let { badges -> id to badges }
                            }.toMap()
                    }
                }.onEach { newBadges -> dispatchIfCurrent(Action.UpdateSourceChannelBadges(newBadges)) }
                .catch { e -> logError<ChatViewModel>(e) { "Source channel badges pipeline failed" } }
                .launchIn(scope)

            // Debounced independently of chat/emote data so that busy chat activity
            // (which changes `chatters` on every message batch) can't keep resetting
            // this timer and starve it of a chance to ever fire.
            val debouncedWord =
                inputState
                    .map { inputState ->
                        val word =
                            inputState.message
                                .substring(
                                    startIndex = 0,
                                    endIndex = inputState.selectionRange.first,
                                ).takeLastWhile { it != ' ' }
                        word to inputState.lastChangeWasAutoCompleteSelection
                    }.debounce { (_, isAutoCompleteSelection) ->
                        if (isAutoCompleteSelection) {
                            AUTOCOMPLETE_SELECTION_HOLD
                        } else {
                            AUTOCOMPLETE_TYPING_DEBOUNCE
                        }
                    }.map { (word, _) -> word }

            state
                .filterIsInstance<State.Chatting>()
                .map { state ->
                    Triple(
                        state.pickableEmotes,
                        state.chatters,
                        state.recentEmotes,
                    )
                }.distinctUntilChanged()
                .combine(debouncedWord) { data, word -> word to data }
                .mapLatest { (word, data) ->
                    val (pickableEmotes, chatters, recentEmotes) = data
                    withContext(dispatchersProvider.default) {
                        filterAutocompleteItemsUseCase(
                            filter = word,
                            allEmotesMap = buildAllEmotesMap(pickableEmotes),
                            recentEmotes = recentEmotes,
                            chatters = chatters,
                        )
                    }
                }.onEach { autoCompleteItems ->
                    dispatchInputIfCurrent(
                        InputAction.UpdateAutoCompleteItems(autoCompleteItems),
                    )
                }.catch { e -> logError<ChatViewModel>(e) { "Autocomplete pipeline failed" } }
                .launchIn(scope)
        }
    }
}

// pickableEmotes only changes on UpdateEmotes, but Chatting is copied on every incoming chat
// message (AddMessages) and allEmotesMap is read on every recomposition of the chat list, so
// rebuilding it from scratch each time showed up as a real CPU cost (confirmed via JFR
// profiling on a high-traffic channel). Cache the last result, keyed by list identity, since
// unrelated copy() calls reuse the same pickableEmotes reference.
private object AllEmotesMapCache {
    private var key: ImmutableList<EmoteSetItem>? = null
    private var value: ImmutableMap<String, Emote>? = null

    fun getOrCompute(pickableEmotes: ImmutableList<EmoteSetItem>): ImmutableMap<String, Emote> {
        value?.let { cached -> if (key === pickableEmotes) return cached }
        return buildAllEmotesMap(pickableEmotes).also {
            key = pickableEmotes
            value = it
        }
    }
}

private fun buildAllEmotesMap(pickableEmotes: List<EmoteSetItem>): ImmutableMap<String, Emote> =
    pickableEmotes
        .asSequence()
        .filterIsInstance<EmoteSetItem.Emote>()
        .map { item -> item.emote }
        .distinctBy { emote -> emote.name }
        .associateBy { emote -> emote.name }
        .toImmutableMap()

private const val STREAM_REFRESH_ATTEMPTS = 3
private val STREAM_REFRESH_INTERVAL = 20.seconds
