package id.mola.galery.data

import android.content.Context
import id.mola.galery.model.MediaItem

private const val LOCKED_ALBUMS_KEY = "locked_albums"

fun lockedAlbumKey(album: String, albumId: Long): String =
    if (albumId != 0L) "id:$albumId" else "name:" + album.trim().lowercase()

fun loadLockedAlbums(context: Context): Set<String> =
    context.getSharedPreferences("mola", Context.MODE_PRIVATE)
        .getStringSet(LOCKED_ALBUMS_KEY, emptySet())
        .orEmpty()
        .map { it.trim() }
        .filter { it.isNotEmpty() }
        .toSet()

fun setAlbumLocked(
    context: Context,
    album: String,
    albumId: Long,
    locked: Boolean
): Set<String> {
    val key = lockedAlbumKey(album, albumId)
    val legacyName = album.trim()
    val current = loadLockedAlbums(context)
        .filterNot {
            it == key ||
                it.equals(legacyName, ignoreCase = true) ||
                it.equals("name:" + legacyName.lowercase(), ignoreCase = true)
        }
        .toSet()
    val updated = if (locked) current + key else current
    context.getSharedPreferences("mola", Context.MODE_PRIVATE)
        .edit()
        .putStringSet(LOCKED_ALBUMS_KEY, updated)
        .apply()
    return updated
}

fun isAlbumKeyLocked(
    lockedAlbums: Set<String>,
    album: String,
    albumId: Long
): Boolean {
    val key = lockedAlbumKey(album, albumId)
    return lockedAlbums.any {
        it == key ||
            it.equals(album.trim(), ignoreCase = true) ||
            it.equals("name:" + album.trim().lowercase(), ignoreCase = true)
    }
}

fun isAlbumLocked(context: Context, album: String, albumId: Long): Boolean =
    isAlbumKeyLocked(loadLockedAlbums(context), album, albumId)

fun isMediaInLockedAlbum(context: Context, item: MediaItem): Boolean =
    item.vaultId == null && isAlbumLocked(context, item.album, item.albumId)

fun lockedAlbumItems(context: Context, items: List<MediaItem>): List<MediaItem> {
    val lockedAlbums = loadLockedAlbums(context)
    if (lockedAlbums.isEmpty()) return emptyList()
    return items.filter { item ->
        item.vaultId == null &&
            isAlbumKeyLocked(lockedAlbums, item.album, item.albumId)
    }
}
