package com.flowkey.keyboard.data

object Dictionary {
    private val ru = listOf(
        "привет","пожалуйста","спасибо","как","дела","хорошо","сегодня","завтра","вчера",
        "да","нет","можно","нужно","будет","есть","это","что","где","когда","почему",
        "я","ты","мы","они","он","она","вы","меня","тебя","нас","вас",
        "приложение","клавиатура","сообщение","работа","дом","город","время","человек",
        "текст","номер","телефон","адрес","почта","встреча","здравствуйте","до","свидания",
        "извините","конечно","сейчас","потом","очень","тоже","ещё","уже","или","если",
        "потому","буду","был","была","были","может","надо","просто","хочу","люблю"
    )

    private val en = listOf(
        "hello","please","thanks","how","are","you","good","today","tomorrow","yesterday",
        "yes","no","can","need","will","have","this","what","where","when","why",
        "i","we","they","he","she","me","my","your","our","the","and","to","of",
        "app","keyboard","message","work","home","city","time","person",
        "text","number","phone","address","email","meeting","sorry","now","later",
        "very","also","just","want","love","with","from","about","ok","great"
    )

    fun suggest(prefix: String, language: String): List<String> {
        val p = prefix.trim().lowercase()
        if (p.isEmpty()) return emptyList()
        val source = if (language == "ru") ru else en
        val starts = source.filter { it.startsWith(p) && it != p }
        val contains = source.filter { !it.startsWith(p) && it.contains(p) }
        return (starts + contains).take(3)
    }
}
