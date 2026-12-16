package dev.androkern.app.setup

import dev.androkern.installer.catalog.App
import dev.androkern.installer.catalog.AppGroup

/** One radio option of a choice group: the ids it stands for (empty = "None"). */
data class ChoiceOption(val label: String, val ids: Set<String>, val detail: String? = null)

/**
 * The pure side of the app choice in the desktop card: which options each group offers, which one a set of installed ids
 * corresponds to, and what the total size is. Everything comes from the catalog (`catalog/apps/`), so a new app there shows up
 * without code here. Browsers: None / each browser / Both (all browsers). Editors: None / each editor (one at a time).
 */
object AppChoices {
    fun groupIds(apps: List<App>, group: AppGroup): Set<String> = apps.filter { it.group == group }.map { it.id }.toSet()

    fun options(apps: List<App>, group: AppGroup): List<ChoiceOption> {
        val inGroup = apps.filter { it.group == group }
        val each = inGroup.map { ChoiceOption(it.name, setOf(it.id), "${it.note} About ${it.diskMb} MB.") }
        val both = if (group == AppGroup.BROWSER && inGroup.size > 1)
            listOf(ChoiceOption("Both", inGroup.map { it.id }.toSet(), "${inGroup.joinToString(" and ") { it.name }}. About ${inGroup.sumOf { it.diskMb }} MB.")) else emptyList()
        return listOf(ChoiceOption("None", emptySet(), "Nothing extra to install.")) + each + both
    }

    /** Index of the option that equals the part of [selected] that belongs to [group]; -1 when none does (for example two editors). */
    fun indexOf(options: List<ChoiceOption>, groupIds: Set<String>, selected: Set<String>): Int =
        options.indexOfFirst { it.ids == selected.intersect(groupIds) }

    /** [selected] with the group's part replaced by [option]. Apps of the other group stay as they are. */
    fun withChoice(selected: Set<String>, groupIds: Set<String>, option: ChoiceOption): Set<String> = (selected - groupIds) + option.ids

    /** Disk the desktop plus [selected] needs, in MB (the add-on's own size plus each chosen app's). */
    fun totalMb(coreMb: Int, apps: List<App>, selected: Set<String>): Int = coreMb + apps.filter { it.id in selected }.sumOf { it.diskMb }

    /** Short sentence of what is chosen, for the installed card ("Firefox and Cursor", "No extra apps"). */
    fun summary(apps: List<App>, selected: Set<String>): String {
        val names = apps.filter { it.id in selected }.map { it.name }
        return when (names.size) { 0 -> "No extra apps"; 1 -> names[0]; else -> names.dropLast(1).joinToString(", ") + " and " + names.last() }
    }

    /** What the apps stage of a running job is called in the progress list. */
    fun hasDownload(apps: List<App>, ids: Set<String>): Boolean = apps.any { it.id in ids && it.tarball != null }
}
