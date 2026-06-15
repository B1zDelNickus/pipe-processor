package ru.avasilevich.pipe_processor

import java.io.File

object CsvTestDataGenerator {

    private val FIRST_NAMES = listOf(
        "Иван", "Пётр", "Александр", "Михаил", "Дмитрий", "Сергей", "Андрей", "Алексей",
        "Максим", "Евгений", "Артём", "Илья", "Кирилл", "Матвей", "Роман", "Арсений",
        "Владислав", "Егор", "Арсений", "Даниил", "Никита", "Марк", "Тимофей", "Владимир",
        "Анна", "Мария", "Елена", "Дарья", "Алиса", "Виктория", "Екатерина", "Наталья",
        "Светлана", "Ольга", "Татьяна", "Юлия", "Ирина", "Тамара", "Валентина", "Людмила"
    )

    private val LAST_NAMES = listOf(
        "Иванов", "Петров", "Сидоров", "Смирнов", "Кузнецов", "Попов", "Васильев",
        "Соколов", "Михайлов", "Новиков", "Морозов", "Волков", "Зайцев", "Борисов",
        "Яковлев", "Григорьев", "Романов", "Воробьёв", "Седов", "Егоров", "Козлов",
        "Николаев", "Макаров", "Захаров", "Лебедев", "Семёнов", "Фёдоров", "Абрамов",
        "Глазунов", "Комаров"
    )

    private val POSITIONS = listOf(
        "Разработчик", "Тестировщик", "Аналитик", "Дизайнер", "Менеджер",
        "Архитектор", "DevOps", "Data Scientist", "PM", "Tech Lead",
        "Backend Developer", "Frontend Developer", "Fullstack Developer",
        "QA Engineer", "System Administrator", "Database Administrator",
        "Security Engineer", "Cloud Engineer", "Mobile Developer", "Scrum Master"
    )

    private val DOMAINS = listOf("mail.ru", "yandex.ru", "gmail.com", "outlook.com", "bk.ru")

    fun generateRecord(): String {
        val name = FIRST_NAMES.random()
        val surname = LAST_NAMES.random()
        val age = (22..65).random()
        val email = "${name.lowercase()}.${surname.lowercase()}${(1..999).random()}@${DOMAINS.random()}"
        val position = POSITIONS.random()
        val experience = (0..30).random()
        return "$name;$surname;$age;$email;$position;$experience"
    }

    fun generateCsv(file: File, recordCount: Int) {
        file.parentFile?.mkdirs()
        file.bufferedWriter().use { writer ->
            writer.write("имя;фамилия;возраст;электронная почта;должность;опыт работы в годах")
            writer.newLine()
            repeat(recordCount) {
                writer.write(generateRecord())
                writer.newLine()
            }
        }
    }

    fun generateCsvFiles(dir: File, fileCount: Int, recordsPerFile: Int): List<File> {
        dir.mkdirs()
        return (1..fileCount).map { i ->
            val file = File(dir, "employees_$i.csv")
            generateCsv(file, recordsPerFile)
            file
        }
    }
}
