package com.gnosis.biblioteca

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

class LibraryRepository(context: Context) {
    private val preferences = context.getSharedPreferences("gnosis_library", Context.MODE_PRIVATE)

    fun books(): List<Book> {
        val saved = JSONArray(preferences.getString("books", "[]"))
        val userBooks = buildList {
            for (i in 0 until saved.length()) {
                val item = saved.optJSONObject(i) ?: continue
                add(Book(
                    id = item.optString("id"),
                    title = item.optString("title"),
                    author = item.optString("author"),
                    content = item.optString("content")
                ))
            }
        }
        return bundledBooks + userBooks
    }

    fun addBook(book: Book) {
        val current = books().filterNot(Book::bundled).toMutableList()
        current += book
        preferences.edit().putString("books", JSONArray().apply {
            current.forEach { put(JSONObject().apply {
                put("id", it.id)
                put("title", it.title)
                put("author", it.author)
                put("content", it.content)
            }) }
        }.toString()).apply()
    }

    fun removeBook(id: String) {
        val remaining = books().filter { !it.bundled && it.id != id }
        preferences.edit().putString("books", JSONArray().apply {
            remaining.forEach { put(JSONObject().apply {
                put("id", it.id)
                put("title", it.title)
                put("author", it.author)
                put("content", it.content)
            }) }
        }.toString()).apply()
    }

    fun links(): List<WebLink> {
        val saved = JSONArray(preferences.getString("links", "[]"))
        val custom = buildList {
            for (i in 0 until saved.length()) {
                val item = saved.optJSONObject(i) ?: continue
                add(WebLink(item.optString("id"), item.optString("title"), item.optString("description"), item.optString("url")))
            }
        }
        return bundledLinks + custom
    }

    fun addLink(link: WebLink) {
        val current = links().filterNot(WebLink::bundled) + link
        preferences.edit().putString("links", JSONArray().apply {
            current.forEach { put(JSONObject().apply {
                put("id", it.id)
                put("title", it.title)
                put("description", it.description)
                put("url", it.url)
            }) }
        }.toString()).apply()
    }

    fun search(query: String): List<Passage> {
        val terms = query.lowercase().split(Regex("[^\\p{L}\\p{N}]+"))
            .filter { it.length > 2 }.toSet()
        if (terms.isEmpty()) return emptyList()
        return books().flatMap { book ->
            book.paragraphs().mapIndexedNotNull { index, text ->
                val lower = text.lowercase()
                val score = terms.sumOf { term -> if (lower.contains(term)) 1 + lower.windowed(term.length).count { it == term } else 0 }
                if (score > 0) Passage(book, index, text, score) else null
            }
        }.sortedWith(compareByDescending<Passage> { it.score }.thenBy { it.book.title }).take(30)
    }

    companion object {
        private val bundledBooks = listOf(
            Book(
                id = "three-factors",
                title = "Los Tres Factores de la Revolución de la Conciencia",
                author = "Guía de estudio introductorio",
                bundled = true,
                content = """
                    INTRODUCCIÓN
                    Esta guía presenta tres principios de trabajo interior: observarse con sinceridad, transformar la energía y servir de manera consciente. Son invitaciones a la práctica cotidiana, no fórmulas mágicas. El estudiante puede contrastar cada idea con su experiencia, conservar lo que le resulte útil y actuar siempre con respeto hacia sí mismo y hacia los demás.

                    PRIMER FACTOR: MORIR PSICOLÓGICAMENTE
                    En esta tradición, “morir” significa reconocer y debilitar hábitos que producen sufrimiento: orgullo, resentimiento, miedo, codicia o reacciones automáticas. No se trata de dañarse ni de rechazar las emociones. El primer paso es mirar lo que ocurre sin justificarlo: ¿qué pensamiento apareció?, ¿qué sensación lo acompaña?, ¿qué consecuencia tendría actuar impulsivamente?
                    La autoobservación puede practicarse durante una conversación, al trabajar o al descansar. Cuando aparece una reacción intensa, una pausa breve y una respiración tranquila permiten responder con mayor libertad. Anotar después lo sucedido ayuda a descubrir patrones repetidos. La comprensión paciente suele ser más eficaz que la condena personal.
                    Ejercicio: al final del día elige un momento de tensión. Describe los hechos concretos, identifica la emoción y reconoce qué necesidad había detrás. Pregúntate qué respuesta habría sido más clara y compasiva. El propósito no es alcanzar perfección inmediata, sino aumentar la atención y reducir el daño que causan los automatismos.

                    SEGUNDO FACTOR: NACER A UNA NUEVA COMPRENSIÓN
                    El nacimiento interior puede entenderse como desarrollar cualidades que antes estaban poco ejercitadas: serenidad, atención, discernimiento, paciencia y creatividad. La meditación, el estudio y el cuidado del cuerpo crean condiciones favorables, pero el cambio se comprueba en la vida diaria: escuchar mejor, cumplir compromisos y reconocer los propios errores.
                    Una práctica sencilla consiste en sentarse cómodamente durante unos minutos, mantener la espalda relajada y observar la respiración natural. Cuando la mente se distraiga, se reconoce la distracción y se vuelve con amabilidad al presente. No hace falta forzar la respiración ni buscar experiencias extraordinarias. La constancia moderada vale más que sesiones ocasionales agotadoras.
                    El discernimiento requiere equilibrio. Las ideas espirituales pueden inspirar, pero no sustituyen la atención médica, el pensamiento crítico ni el diálogo respetuoso. Una persona puede adaptar el ejercicio a su cultura, salud y circunstancias.

                    TERCER FACTOR: SACRIFICIO POR LA HUMANIDAD
                    Este principio propone convertir la comprensión en ayuda concreta. Compartir conocimiento con humildad, acompañar a alguien, cuidar los espacios comunes o realizar el propio trabajo con honestidad son formas cotidianas de servicio. Ayudar no significa imponer creencias, descuidar límites personales ni esperar reconocimiento.
                    El servicio equilibrado nace de la empatía y considera las necesidades reales de la otra persona. A veces ayudar será escuchar; en otros casos será ofrecer recursos, colaborar en una tarea o respetar el deseo de privacidad. Antes de actuar, conviene preguntar qué apoyo sería bienvenido.

                    INTEGRACIÓN PRÁCTICA
                    Los tres factores se apoyan mutuamente: la observación permite comprender hábitos, la práctica consciente fortalece nuevas capacidades y el servicio ofrece una oportunidad real para expresarlas. Una agenda semanal puede incluir unos minutos de reflexión, estudio de una idea y una acción concreta de cooperación.
                    Para revisar el progreso, pregúntate: ¿me doy cuenta antes de mis reacciones?, ¿puedo pausar sin maltratarme?, ¿mis decisiones son más responsables?, ¿mi ayuda respeta la libertad ajena? Las respuestas honestas orientan el siguiente paso. No hay necesidad de compararse con otros.

                    GLOSARIO Y CIERRE
                    Autoobservación es atender pensamientos, emociones y acciones mientras ocurren. Atención consciente es volver deliberadamente a la experiencia presente. Servicio es una acción útil realizada con respeto y sin coacción. Revolución de la conciencia nombra aquí un cambio gradual en la manera de comprender y actuar.
                    Esta guía es una introducción para lectura y reflexión. Elige prácticas seguras, mantén una actitud crítica y busca acompañamiento profesional cuando una dificultad afecte tu salud o bienestar. El aprendizaje interior se expresa, sobre todo, en una vida más lúcida, amable y responsable.
                """.trimIndent()
            ),
            Book(
                id = "psychology-practical",
                title = "Psicología Revolucionaria - Guía Práctica",
                author = "Manual introductorio de autoestudio",
                bundled = true,
                content = """
                    PROPÓSITO DE LA GUÍA
                    La psicología revolucionaria estudia, en sentido práctico, cómo conocemos nuestros hábitos y cómo podemos elegir respuestas más conscientes. Esta guía ofrece ejercicios de observación y reflexión. No reemplaza la psicoterapia ni los cuidados de salud, y no propone juzgar o diagnosticar a otras personas.

                    ATENCIÓN Y AUTOCONOCIMIENTO
                    La atención suele dispersarse entre recuerdos, planes y estímulos. Observar esa dispersión con curiosidad es ya un ejercicio de conocimiento. En una actividad cotidiana, intenta notar los pasos que realizas, el tono emocional y las expectativas presentes. Si te descubres distraído, regresa a la tarea sin reproches.
                    Mantén un diario breve con tres columnas: situación, reacción y alternativa posible. Describe situaciones observables en lugar de etiquetarte. “Interrumpí a mi colega cuando sentí prisa” aporta más información que “soy una mala persona”. La precisión abre oportunidades de cambio y evita convertir la reflexión en autocastigo.

                    EMOCIONES Y REACCIONES
                    Las emociones contienen información, pero no siempre indican la mejor acción. El enfado puede señalar un límite; el miedo puede advertir incertidumbre; la tristeza puede acompañar una pérdida. Nombrar una emoción, percibir sus sensaciones y esperar antes de actuar ayuda a responder con más cuidado.
                    Prueba la secuencia PAUSA: Para un instante; Atiende a la respiración normal; Ubica pensamiento y emoción; Selecciona una acción segura; Actúa y luego observa el resultado. Si la situación implica peligro, prioriza salir a un lugar seguro y pedir ayuda. No uses la pausa para tolerar abuso o ignorar una necesidad urgente.

                    PATRONES Y HÁBITOS
                    Los patrones se forman por repetición y contexto. Para modificar uno, identifica el desencadenante, reduce obstáculos para la conducta que deseas y define un paso pequeño. Si el teléfono interrumpe el estudio, puedes dejarlo fuera de alcance durante veinte minutos. Si la práctica meditativa se posterga, enlázala con una rutina estable, como después del desayuno.
                    Un tropiezo es información, no una sentencia. Revisa qué condición faltó y ajusta el plan. El descanso, la alimentación, la salud y el apoyo social influyen en la capacidad de atención. Una práctica sostenible reconoce los límites reales.

                    RELACIONES Y ESCUCHA
                    La vida psicológica se desarrolla también en relación con otros. Escuchar activamente implica dejar terminar, resumir lo entendido y preguntar antes de aconsejar. Expresar un límite con claridad —“ahora no puedo, pero puedo hablar mañana”— protege la relación mejor que aceptar por obligación y acumular resentimiento.
                    Cuando surja un conflicto, separa hechos, interpretaciones y necesidades. Habla desde tu experiencia, evita atribuir intenciones sin evidencia y busca acuerdos concretos. Si existe intimidación o violencia, la prioridad no es negociar a solas: contacta redes de apoyo y servicios especializados.

                    MEDITACIÓN Y REFLEXIÓN
                    Elige una postura cómoda y estable. Durante cinco minutos nota la respiración tal como es. Al aparecer pensamientos, reconócelos y vuelve al ancla elegida. También puedes caminar con atención, percibiendo los pasos y el entorno. Detén la práctica si te produce malestar significativo y consulta a un profesional si lo necesitas.
                    Al terminar, escribe una observación práctica para aplicar ese día. La meditación no busca eliminar la mente ni fabricar estados especiales; ofrece un espacio para notar y elegir. Su calidad se mide por la manera en que favorece claridad y cuidado.

                    PLAN DE SIETE DÍAS
                    Día uno: registra una situación y tu reacción. Día dos: practica la secuencia PAUSA una vez. Día tres: escucha a alguien sin interrumpir. Día cuatro: identifica un hábito y su desencadenante. Día cinco: realiza cinco minutos de atención respiratoria. Día seis: ofrece ayuda preguntando primero qué hace falta. Día siete: revisa qué fue útil y adapta el plan.
                    El cambio profundo es gradual. Cultiva honestidad sin dureza, disciplina sin rigidez y apertura sin credulidad. Cuando una práctica no funciona, aprende de la experiencia y modifica el método.
                """.trimIndent()
            ),
            Book(
                id = "meditation-awakening",
                title = "La Meditación y el Despertar Interior",
                author = "Cuaderno de práctica contemplativa",
                bundled = true,
                content = """
                    QUÉ ES MEDITAR
                    Meditar es entrenar la atención y la relación con la experiencia presente. Existen métodos contemplativos diversos; este cuaderno presenta prácticas sencillas, adaptables y seguras. No es necesario adoptar una creencia determinada ni buscar visiones, sensaciones extraordinarias o resultados inmediatos.
                    El despertar interior puede describirse como una mayor claridad para reconocer lo que ocurre y actuar con intención. Es una metáfora de aprendizaje, no una promesa sobrenatural. La paciencia, el sentido crítico y el cuidado cotidiano son buenos compañeros de la práctica.

                    PREPARAR EL ESPACIO
                    Busca un lugar razonablemente tranquilo y una postura que permita estar alerta sin tensión. Puedes sentarte en una silla con los pies apoyados o recostarte si lo requiere tu cuerpo. Mantén los ojos abiertos o cerrados según te resulte más cómodo. No modifiques la respiración de manera forzada.
                    Empieza con tres a cinco minutos. Una práctica breve y regular permite conocer tus respuestas mejor que prolongar la sesión hasta agotarte. Si hay dolor, cambia la postura. Si aparecen recuerdos intensos o ansiedad, abre los ojos, siente los pies en el suelo y detén la práctica.

                    ATENCIÓN A LA RESPIRACIÓN
                    Nota el aire al entrar y salir, sin intentar controlarlo. Puedes sentir el movimiento del abdomen o el contacto del aire en la nariz. Cuando adviertas que estás pensando, reconoce mentalmente “pensamiento” y vuelve a la sensación elegida. Cada regreso es parte del entrenamiento, no un error.
                    Para cerrar, amplía la atención a los sonidos y al cuerpo. Observa cómo te sientes y decide una transición tranquila hacia la siguiente actividad. Evita evaluar la sesión como buena o mala; anota simplemente qué notaste.

                    OBSERVAR PENSAMIENTOS Y EMOCIONES
                    Los pensamientos aparecen por sí mismos y cambian con el tiempo. En vez de seguir cada historia, observa su forma: recuerdo, anticipación, juicio o planificación. Las emociones también pueden sentirse como calor, presión, agitación o pesadez. Nombrarlas con amabilidad puede reducir la reacción automática.
                    No se trata de suprimir emociones ni de aceptar todas las ideas como verdades. Si un pensamiento requiere una acción práctica, anótala y vuelve a ella después de la sesión. Si el malestar se vuelve intenso o persistente, pausa el ejercicio y busca apoyo apropiado.

                    MEDITACIÓN EN MOVIMIENTO
                    Caminar conscientemente es una alternativa accesible. Elige un trayecto seguro, camina a ritmo natural y nota el contacto de los pies, el equilibrio y los sonidos. Mantén atención al entorno para evitar obstáculos. Cuando la mente se disperse, vuelve a las sensaciones del paso.
                    También se puede llevar atención a una tarea sencilla: lavar una taza, preparar comida o regar una planta. La práctica consiste en estar presente sin exigir que la actividad sea perfecta. Las tareas habituales se convierten en recordatorios amables.

                    CULTIVAR CUALIDADES
                    La serenidad crece cuando hacemos una pausa antes de responder. La compasión comienza por reconocer el sufrimiento propio y ajeno sin perder límites. La gratitud puede practicarse anotando una cosa concreta que haya contribuido al bienestar del día. Estas cualidades son capacidades que se ejercitan, no estados permanentes que deban fingirse.
                    Al final de una sesión, dedica un momento a desear bienestar para ti y para otras personas, sin obligación de sentir algo particular. Convierte el deseo en una conducta posible: hablar con honestidad, pedir disculpas, ofrecer ayuda o descansar.

                    RUTINA Y CIERRE
                    Selecciona una hora realista, una duración breve y un método simple. Registra la práctica en un calendario si eso te motiva; si no, basta con volver mañana. Ajusta la rutina cuando cambien tus circunstancias. La constancia amable es más sostenible que la exigencia extrema.
                    La meditación complementa, pero no sustituye, atención médica, tratamiento psicológico ni apoyo comunitario. El despertar interior se reconoce aquí en pequeñas elecciones más lúcidas: escuchar, cuidar, aprender y participar en la vida con responsabilidad.
                """.trimIndent()
            )
        )

        private val bundledLinks = listOf(
            WebLink("archive", "Internet Archive", "Catálogo abierto de libros y documentos digitalizados.", "https://archive.org/", true),
            WebLink("biblioteca-gnostica", "Biblioteca Gnóstica", "Consulta recursos y textos de estudio de tradición gnóstica.", "https://www.gnosishoy.com/", true),
            WebLink("project-gutenberg", "Project Gutenberg", "Biblioteca digital de obras de dominio público.", "https://www.gutenberg.org/", true)
        )
    }
}
