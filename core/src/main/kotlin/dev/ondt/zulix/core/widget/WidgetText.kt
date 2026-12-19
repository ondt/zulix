package dev.ondt.zulix.core.widget

/**
 * The widget as plain text, for copying: what the web app shows in its place, line by line.
 * A poll is its question, then each option as "count option (voters)", the way the web app
 * lays out an option's row. A to-do list is its title, then each task as "task: description",
 * with a box that says whether it's done, where the web app has its checkbox. A bot's buttons
 * are the heading, then each choice as "short long", as the web app's buttons read. [names] gives
 * voters' names as the web app does (people.get_full_names_for_poll_option).
 */
fun Widget.plainText(names: (List<Int>) -> String, defaultTitle: String = TodoList.DEFAULT_TITLE): String = when (this) {
    is Poll -> (
        listOfNotNull(question.trim().ifEmpty { null }) + options.map { option ->
            val voters = if (option.voterIds.isEmpty()) "" else " (${names(option.voterIds)})"
            "${option.voterIds.size} ${option.text}$voters"
        }
        ).joinToString("\n")

    is TodoList -> (
        listOf(title ?: defaultTitle) + tasks.map { task ->
            val box = if (task.isDone) "☑" else "☐"
            "$box ${task.name}" + if (task.description.isEmpty()) "" else ": ${task.description}"
        }
        ).joinToString("\n")

    is ChoiceForm -> (listOfNotNull(heading.ifEmpty { null }) + choices.map { "${it.shortName} ${it.longName}" }).joinToString("\n")
}
