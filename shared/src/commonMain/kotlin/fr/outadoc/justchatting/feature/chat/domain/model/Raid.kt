package fr.outadoc.justchatting.feature.chat.domain.model

import androidx.compose.runtime.Immutable

@Immutable
public sealed class Raid {
    public abstract val targetId: String
    public abstract val targetLogin: String
    public abstract val targetDisplayName: String
    public abstract val targetProfileImageUrl: String?
    public abstract val viewerCount: Int

    public data class Preparing(
        override val targetId: String,
        override val targetLogin: String,
        override val targetDisplayName: String,
        override val targetProfileImageUrl: String?,
        override val viewerCount: Int,
    ) : Raid()

    public data class Go(
        override val targetId: String,
        override val targetLogin: String,
        override val targetDisplayName: String,
        override val targetProfileImageUrl: String?,
        override val viewerCount: Int,
    ) : Raid()
}
