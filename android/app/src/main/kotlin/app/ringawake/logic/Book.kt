package app.ringawake.logic

import app.ringawake.sync.State
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** How many colors there are for the avatars: `Palette.PEOPLE`. */
const val PALETTE = 5

/** Mine, that no friend has. */
const val ME = PALETTE

/** A shortcut to choose several people. It allows nothing (D40). */
@Serializable
data class Group(val id: String, val name: String, val people: List<String>)

/**
 * What is only on this phone: groups, own names for friends and the number to call them (D17, D64). The server knows none of it.
 */
@Serializable
data class Book(val names: Map<String, String> = emptyMap(), val phones: Map<String, String> = emptyMap(), val groups: List<Group> = emptyList()) {
    fun rename(person: String, name: String?) = copy(names = names.with(person, name))
    fun phone(person: String, number: String?) = copy(phones = phones.with(person, number))
    fun save(group: Group) = copy(groups = if (groups.any { it.id == group.id }) groups.map { if (it.id == group.id) group else it } else groups + group)
    fun remove(group: String) = copy(groups = groups.filter { it.id != group })

    /** Whoever is no longer a friend leaves the names, the numbers and the groups. */
    fun forget(person: String) = Book(names - person, phones - person, groups.map { it.copy(people = it.people - person) }.filter { it.people.isNotEmpty() })

    private fun Map<String, String>.with(key: String, value: String?) = value?.trim().let { if (it.isNullOrEmpty()) this - key else this + (key to it) }

    fun encode(): String = Json.encodeToString(serializer(), this)

    companion object {
        /** What is on disk may be from another version. */
        fun decode(text: String?): Book = try {
            if (text == null) Book() else READER.decodeFromString(serializer(), text)
        } catch (_: IllegalArgumentException) {
            Book()
        }

        private val READER = Json { ignoreUnknownKeys = true }
    }
}

/**
 * One color for each person, always the same for the same list. Nobody repeats a color while there is one free, and whoever comes
 * later never changes the color of those who were there.
 */
fun colorsOf(people: List<String>): Map<String, Int> {
    val used = IntArray(PALETTE)
    val colors = LinkedHashMap<String, Int>()
    for (person in people) {
        if (person in colors) continue
        val least = used.min()
        var color = ownColor(person)
        while (used[color] != least) color = (color + 1) % PALETTE
        used[color]++
        colors[person] = color
    }
    return colors
}

/** By the order in which they were linked. */
fun colorsOf(state: State): Map<String, Int> =
    colorsOf((state.friends.map { it.person to it.since } + state.linking.map { it.person to it.since }).sortedBy { it.second }.map { it.first })

fun ownColor(id: String): Int = id.fold(7) { sum, c -> (sum * 31 + c.code) % 997 } % PALETTE
