# SimplySats {#top}

Usa este manual desde el teléfono: sigue el orden en que usarás la app. Toca un enlace para saltar a una sección
relacionada, y la flecha atrás para volver donde estabas.

## Contenido {#contents}

1. [Qué es SimplySats y qué no es](#about)
2. [Los tres niveles de frío](#levels)
3. [Primeros pasos](#start)
4. [Recibir](#receive)
5. [Enviar](#send)
6. [Saldo e Historial](#history)
7. [Copias de seguridad](#backups)
8. [Restaurar e importar](#restore)
9. [Barrer una clave en papel](#sweep)
10. [Red y privacidad](#privacy)
11. [Qué verifica el teléfono y en qué confía](#verifies)
12. [El Inkan Checker](#inkan)
13. [Notas de seguridad](#safety)
14. [Instalar, verificar y actualizar](#install)
15. [Funciona con otros monederos](#interop)
16. [Estándares BRC usados](#brc)
17. [Diferencias con SimplyCash](#simplycash)
18. [Idiomas](#languages)
19. [Informar de un problema de seguridad](#security-report)
20. [Sin garantía y tu responsabilidad](#warranty)
21. [Créditos y licencias](#credits)
22. [Más documentación](#docs)

## Qué es SimplySats y qué no es {#about}

**Beta.** SimplySats es una versión candidata para pruebas. Usa solo cantidades pequeñas, guarda tus palabras de
recuperación en papel y prueba una restauración antes de confiarle más.

**¿Ya usas una versión anterior? Instala el nuevo APK ENCIMA de la app antigua y toca Actualizar. NO la desinstales
antes y NO borres sus datos: cualquiera de las dos cosas borra todos los monederos del teléfono, y solo tus palabras de
recuperación los devuelven.**
Pasos: [Instalar, verificar y actualizar](#install).

Se animan las auditorías y los informes de errores. Abre una incidencia (issue) para un error. Para un problema de seguridad, sigue
[Informar de un problema de seguridad](#security-report) en lugar de abrir una incidencia pública.

**Un monedero Android sencillo para guardar BSV en almacenamiento en frío.** Tus palabras de copia restauran todas las monedas. El teléfono
puede ser solo de observación: recibe y muestra el saldo mientras las claves quedan en papel o en un dispositivo aparte sin conexión.
Los depósitos se comprueban en el teléfono contra encabezados de bloque que él mismo verifica. Las consultas van por Tor, repartidas entre servidores
públicos de distintos operadores, y tu clave pública extendida (xpub) nunca sale del teléfono.

SimplySats es una bifurcación (fork) mantenida y un rediseño del [monedero SimplyCash](https://github.com/simplycash/simplycashwallet)
(MIT). SimplyCash lleva más de seis años sin mantenimiento: su último cambio de código fue el 2020-08-19 UTC (commit
`773d541` en su rama principal; el código fuente dice versión 0.0.99, su última versión etiquetada es v0.0.98). Su app dependía además de su propio servidor de sincronización. SimplySats conserva la
forma sencilla que hizo bueno a SimplyCash, la reconstruye de forma nativa para Android y no necesita ningún servidor propio: consulta
servidores públicos por Tor y comprueba cada depósito en el teléfono. SimplySats es un proyecto independiente. No está afiliado a Simply Cash Limited ni respaldado por ella. Partió del código fuente de SimplyCash con licencia MIT, cuyo aviso de derechos de autor se conserva. No lo produce el Tor Project ni lleva ninguna garantía suya. Los servidores integrados (GorillaPool y
Satoshi.io) son servidores públicos de terceros, sin ningún acuerdo con este proyecto, y pueden dejar de funcionar en cualquier momento. Más sobre las diferencias: [Diferencias con SimplyCash](#simplycash).

Gratis, de código abierto bajo la licencia MIT, solo BSV. Por RexStarBSV. Las licencias están en [Créditos y licencias](#credits).

### Qué es {#is}

**Es** un monedero pequeño para guardar BSV a salvo durante años y hacer pagos sencillos:

- un saldo comprobado, un código QR de recepción, enviar, historial, barrido ([Recibir](#receive), [Enviar](#send), [Saldo e Historial](#history), [Barrer una clave en papel](#sweep));
- varios monederos por teléfono, cada uno con sus propias palabras, su propia comprobación de copia y su propio sello, para que nunca se confundan;
- 24 palabras BIP 39 por defecto (12 como opción), con una palabra 25 opcional;
- una sola ruta de derivación para toda la vida, `m/44'/0'/0'`, de modo que cualquier herramienta BIP 39 que acepte una ruta personalizada pueda abrir tus monedas
  sin SimplySats ([Restaurar e importar](#restore));
- una comprobación de la copia antes de la primera recepción: escribes de nuevo cada palabra y no aparece ninguna dirección hasta que coinciden ([Primeros pasos](#start));
- barridos de claves antiguas en papel (WIF y BIP 38) y una importación en un solo sentido de monedas desde otros monederos (SimplyCash, otras palabras BIP 39, Electrum y ElectrumSV, el antiguo Electrum 1.x);
- envío por PayMail;
- una cotización opcional que escribes tú mismo, mostrada como una segunda cifra junto a tus importes (solo para mostrar; SimplySats nunca consulta un precio);
- un archivo de copia cifrado en el formato abierto [age](https://age-encryption.org), que cualquier ordenador abre con la
  herramienta de descifrado incluida, y una hoja de copia en papel imprimible ([Copias de seguridad](#backups)).

### Qué no es {#is-not}

**No es:**

- un monedero para tokens u ordinales (las salidas de 1 satoshi nunca se gastan, así que un ordinal que te envíen no se quema como comisión);
- un monedero de apps BRC-100: no se conecta a ninguna app;
- un receptor de PayMail: no tiene alias (handle);
- un monedero de hardware: un teléfono sin conexión no tiene chip seguro;
- un monedero de BCH o BTC. SimplySats solo admite BSV: ninguna otra red, formato de dirección, saldo, escaneo ni barrido.

No hay cuentas, ni correo, ni analítica, ni informe de fallos, ni llamada de anuncios o actualización, ni comisión, ni activación de
pago. Busca versiones nuevas: Más > Acerca de, o sigue las versiones publicadas del repositorio. No hay ningún servidor nuestro, y tampoco necesitas ejecutar un nodo ni un servidor. Consulta [Red y privacidad](#privacy).

## Los tres niveles de frío {#levels}

Eliges un nivel para cada monedero cuando lo creas. La app indica en pantalla el nivel del monedero. Más adelante un monedero puede pasar a un nivel más frío sin mover monedas ni cambiar direcciones: Más > Cambiar nivel de frío.

- **1. Teléfono.** Las claves están en el teléfono, selladas con tu PIN o contraseña y el hardware seguro del teléfono. Palabras en papel. No es frío. Cualquiera que se haga con este teléfono puede gastar. Es lo más sencillo de usar. Requiere Android 11 o posterior y un bloqueo fuerte: una contraseña de 8 o más caracteres o un PIN de 10 o más dígitos.
- **2. Papel.** Las claves están en papel. Las palabras se generan en el teléfono, se muestran una vez y se escriben de nuevo para la comprobación de la copia; después el teléfono conserva solo la clave pública de la cuenta (xpub). Este teléfono no puede gastar. Para gastar escribes tus palabras, con todas las radios apagadas, para un solo pago. Consulta [Enviar desde papel](#send-paper).
- **3. Dispositivo firmante sin conexión.** Las claves están en un dispositivo aparte sin conexión que ejecuta un firmante sin conexión compatible. El teléfono conserva la xpub. Los gastos se firman en tu dispositivo sin conexión. Un teléfono mantenido sin conexión aleja tus palabras de internet, pero no tiene un chip seguro como un monedero de hardware dedicado. Los pagos van y vienen mediante código QR animado.

El nivel 3 está desactivado por ahora: las versiones de lanzamiento muestran la opción en gris y deshabilitada con "Aún no disponible". Su
documentación se queda en este repositorio para poder auditarla junto con su código, consulta [Más documentación](#docs).

Los niveles 2 y 3 funcionan en Android 7.0 y posterior. El nivel 1 guarda claves que pueden gastar en el teléfono, así que necesita la protección de claves más fuerte de Android 11 y posterior. Las versiones anteriores no la tienen, y los teléfonos antiguos a menudo carecen de chip seguro. En un teléfono con Android 10 o anterior, la app lo dice cuando creas o restauras un monedero: el nivel 1 aparece en gris y el nivel 2 ya está elegido. Un archivo de copia hecho en un teléfono más nuevo se abre igualmente allí, y sus monederos de nivel 2 y de solo observación se restauran; los de nivel 1 quedan fuera, y cada uno se puede restaurar en el nivel 2 escribiendo sus palabras desde el papel.

Siguiente: [Primeros pasos](#start).

## Primeros pasos {#start}

### Crear un monedero {#setup}

La configuración ofrece cinco formas de empezar: un monedero nuevo, restaurar desde palabras, importar desde otro monedero, restaurar desde un archivo de copia, o observar un monedero a partir de su clave pública. Nada puede recibir dinero hasta que la copia esté comprobada. Elige primero el nivel: [Los tres niveles de frío](#levels). Para traer un monedero existente, ve a [Restaurar e importar](#restore).

### Tus palabras {#words}

Las 24 palabras de un monedero nuevo se muestran una vez, con la línea de ruta y un sello. Las escribes en papel. En un teléfono real esta pantalla bloquea las capturas de pantalla. Las palabras BIP 39 de un monedero nuevo son siempre en inglés. Un monedero nuevo también puede llevar una palabra 25 opcional. Escribe la línea de ruta bajo las palabras: consulta [Copias de seguridad](#backups).

### Comprueba la copia {#prove}

Escribes de nuevo cada palabra desde tu papel, en orden, antes de que se abra el monedero. No aparece ninguna dirección hasta que coinciden. Una palabra incorrecta o una palabra 25 incorrecta no firma nada.

La app dice, en la pantalla de palabras de un monedero nuevo y en la pantalla Copia del monedero, que borrar sus datos o desinstalarla borra todos los monederos: consulta [Notas de seguridad](#safety).

Siguiente: [Recibir](#receive).

## Recibir {#receive}

### Inicio {#home}

Inicio muestra el saldo comprobado, la cantidad que está informada pero aún no comprobada, y tu dirección de recepción como código QR. El sello bajo el código te permite comparar la dirección con la del papel. Mantén pulsado para escanear. Los términos se explican en [Saldo e Historial](#history). Después de desbloquear, la app se abre en Inicio.

### Solicitar un importe {#request}

Solicitar un importe pone un importe dentro del código QR para que quien paga no tenga que escribirlo o, con Recibir cualquier importe marcado, muestra un código de dirección simple sin importe. Si no se pide nada, quien paga elige el importe.

### Mostrar a quien paga {#show-payer}

Después de solicitar un importe, una vista a pantalla completa que giras hacia quien paga: solo el importe y el código QR, en un marco verde con una suave ondulación. No se muestran tu saldo, el nombre del monedero, los sellos ni la ruta. Toca dos veces para cerrar. Para una solicitud sin importe muestra un código de dirección simple en el marco verde, y nada que te identifique.

### La tarjeta de recepción {#receive-card}

La tarjeta de recepción impresa muestra la dirección completa para entregar a quien paga, de modo que su sello de dirección pueda recrearse desde el papel. Su Print ID y el sello de página nunca llevan el sello del monedero. Consulta [Copias de seguridad](#backups).

### Mientras un barrido está en espera {#home-sweep}

Mientras un barrido aún no está confirmado, Inicio no muestra ninguna dirección de recepción, para que nadie que te pague pueda vincularse con las monedas que moviste. Consulta [Barrer una clave en papel](#sweep).

### Después de una restauración {#home-gap}

Cuando una restauración podría pasar por alto monedas por una racha de direcciones sin usar, Inicio dice cuántas direcciones más quedan antes de ese punto. Consulta [Restaurar e importar](#restore).

Siguiente: [Enviar](#send).

## Enviar {#send}

Enviar lee enlaces y códigos QR `bitcoin:` (BIP 21): abren Enviar con la dirección y el importe ya rellenados. Los pagos pueden ir a alias de PayMail (solo envío). Qué monedas se gastan se elige de la misma forma en todos los dispositivos (BRC-221, consulta [Estándares BRC usados](#brc)). Las salidas de 1 satoshi nunca se gastan.

### Revisa este pago {#check-payment}

Antes de firmar nada, la revisión muestra quién recibe el pago, la comisión, adónde va el cambio y el total que sale del monedero. Antes de que salga cada pago, la transacción firmada se compara con lo que revisaste, byte por byte (salidas, importes, clave de cambio, comisión, monedas), y se comprueba de nuevo en cuanto a scripts, firmas y límites de comisión. Revisa cada dirección y cada importe antes de enviar: los pagos no se pueden revertir ([Notas de seguridad](#safety)).

### Monedas y comisiones {#fees}

Antes de cada gasto se pregunta a un segundo operador independiente por cada moneda; si dice que está gastada o no la conoce, no se firma nada (salvo que pongas el mínimo de fuentes independientes en 1: entonces una moneda sobre la que ninguna segunda fuente pudo responder necesita tu marca para ese pago). El mínimo de fuentes independientes se fija en Red ([Red y privacidad](#privacy)). Solo se gastan monedas comprobadas; los importes informados nunca se gastan ([Saldo e Historial](#history)). La razón por la que se pregunta a un segundo operador, y lo que este llega a saber, está en [Qué verifica el teléfono y en qué confía](#verifies).

### Enviar a mis monederos {#send-own}

Enviar puede elegir de una lista otro monedero de esta app, de modo que la dirección nunca pase por el portapapeles. La revisión nombra el monedero y muestra su sello.

### Enviar desde papel {#send-paper}

Un monedero de nivel 2 no puede gastar por sí solo: escribes tus palabras, con todas las radios apagadas, para un solo pago. El teléfono deriva la clave de cuenta de lo que escribiste y la compara con la del monedero. Los gastos de nivel 3 se firman en tu dispositivo sin conexión y van y vienen mediante código QR animado; cada firma se comprueba contra la clave que el teléfono deriva por sí mismo, sobre la transacción que el teléfono construyó (el nivel 3 está desactivado en esta versión, consulta [Los tres niveles de frío](#levels)).

### PayMail {#paymail}

El envío por PayMail pregunta al host adónde enviar. PayMail funciona por Tor en su propio circuito. Sin Tor la app pregunta primero, una vez por pago, y dice claramente que el host y tu red se verán mutuamente. Lo que aprende un host de PayMail está en [Red y privacidad](#privacy), y los estándares usados están en [Estándares BRC usados](#brc). No se admite recibir por PayMail: SimplySats no tiene alias.

Siguiente: [Saldo e Historial](#history).

## Saldo e Historial {#history}

### Comprobada e Informada {#proven}

Un pago cuenta como **Comprobada** solo cuando sus bytes dan como hash su id de transacción y su prueba de Merkle llega a la raíz de Merkle de un encabezado que tiene el teléfono. Todo lo demás es **Informada**, se muestra más pequeño y nunca se gasta. Consulta [Qué verifica el teléfono y en qué confía](#verifies).

### Historial {#history-list}

Historial enumera cada pago con su fecha e importe, marcado como Comprobada o Informada. Los pagos hechos por un barrido o una importación llevan una nota propia, como From paper key o From wallet import, part 3 of 50. Una nota que escribas nunca se reemplaza. Consulta [Barrer una clave en papel](#sweep).

### Inicio sin conexión {#offline-start}

El último saldo comprobado se muestra con su antigüedad en cada arranque, porque cada inicio es sin conexión ([Red y privacidad](#privacy)). La dirección de recepción y el QR siguen funcionando.

Siguiente: [Copias de seguridad](#backups).

## Copias de seguridad {#backups}

**Las palabras son la copia.** Las palabras BIP 39 (y la palabra 25, si elegiste una) restauran todas las monedas. Ninguna función puede
crear un estado que las palabras no puedan recuperar: no hay etiquetas, contactos, notas, alias ni cuentas extra de las que una moneda
pueda depender. Bajo las palabras escribes una línea, la **línea de ruta**:

```
BIP39  m/44'/0'/0'  P2PKH  gap 20  BSV
```

Con las palabras y esa línea, cualquier herramienta BIP 39 que acepte una ruta personalizada encuentra tus monedas. Nota: muchos monederos de Bitcoin (BTC)
también abren `m/44'/0'` por defecto. Las monedas de este monedero son BSV. Para usar las palabras, consulta [Restaurar e importar](#restore).

Copias adicionales, todas opcionales:

### La hoja de copia en papel {#paper}

Se imprime desde la app (Imprimir hoja de copia). Contiene todo excepto las palabras: casillas numeradas vacías para
escribirlas a mano, el sello y el código del monedero, la ruta, el número de palabras, si se usa una palabra 25 (nunca la
palabra en sí) y una tarjeta de solo observación con el QR de la xpub. La tarjeta de solo observación permite que un teléfono observe el monedero y compare su sello; no puede gastar. Bajo cada sello una pequeña etiqueta indica su clase y qué cubre, y al pie hay un Print ID, el número de página y un sello de página. Se puede añadir una tarjeta de recepción con un QR de dirección ([Recibir](#receive-card)). **Guardar como PDF**
escribe la misma hoja como archivo (cada guardado recibe un Print ID y sellos de página nuevos), sin palabras y sin clave privada. Imprimir las propias palabras es una opción que hay que activar, con una
confirmación escrita. La app nunca guarda una página que muestre tus palabras como un archivo PDF corriente que cualquiera pudiera abrir; esa
página solo se guarda dentro del archivo de copia cifrado. Todo PDF que la app sí guarda no lleva metadatos: ni fecha, ni
dispositivo, ni nombre ni otra información identificativa. Los sellos de la página se explican en [El Inkan Checker](#inkan).

### El archivo de copia cifrado {#backup-file}

Más > Archivo de copia escribe tus monederos en un solo archivo en el formato abierto age, cerrado
con una contraseña de copia aparte (12 o más caracteres, o una frase de 6 palabras que genera la app). La app lo escribe, lo lee
de nuevo y comprueba cada monedero antes de decir que ha terminado. El archivo también lleva la hoja de copia de cada monedero como PDF.
**Guardar también la herramienta de descifrado** (marcada por defecto) escribe una carpeta `simplysats-decrypt`, mediante el selector de carpetas, con
la herramienta age para Windows, Linux y macOS, su licencia, una breve guía y los hashes, y comprueba cada archivo que escribió.

**Probar archivo de copia** abre un archivo y muestra cada monedero con su sello, sin cambiar nada. La configuración ofrece
**Restaurar desde archivo de copia** ([Restaurar e importar](#restore)).

La palabra 25 nunca está en ningún archivo ni en ninguna hoja impresa.

### Abre tu archivo de copia sin SimplySats {#open-file}

El archivo de copia es un archivo age estándar, así que nunca necesitas SimplySats para leerlo. Usa la herramienta incluida (en la
carpeta `simplysats-decrypt`, si dejaste marcada la opción al exportar; los mismos archivos están en el repositorio en `app/src/main/assets/decrypt/`) o cualquier herramienta age
v1:

```
age -d -o backup.json simplysats-backup-2026-12-01.age
```

Escribe la contraseña de copia. Se usa en forma Unicode NFC, que la mayoría de los teclados ya ofrecen. Una frase de 6 palabras de la app
se escribe en minúsculas con un espacio entre las palabras, exactamente como se muestra. En `backup.json`, `words`
son tus palabras BIP 39, `has_passphrase` indica si también hace falta una palabra 25 (nunca está en el archivo), `path` es
`m/44'/0'/0'`, y los registros de solo observación contienen una `xpub` en lugar de palabras. Los monederos de nivel 2 y nivel 3 nunca guardan sus palabras en el teléfono,
así que el archivo de copia contiene solo su clave pública, nunca las palabras. Un monedero de nivel 2 vuelve como nivel 2: gastas
escribiendo las palabras desde tu papel, como antes. Un monedero de nivel 3 vuelve como solo observación: ves sus direcciones y su saldo,
y para gastar vuelves a emparejar tu dispositivo firmante sin conexión, porque el emparejamiento no se guarda en la copia. Tus monedas tampoco
se mueven en ningún caso.

**Advertencia: el `backup.json` descifrado contiene tus palabras. Cualquiera que lo lea puede gastar tus monedas. Bórralo cuando
termines y nunca lo dejes en una carpeta en la nube.**

Las instrucciones por sistema (Windows, Linux, macOS, incluida la nota del primer arranque en macOS) están en la guía de copias del repositorio ([Más documentación](#docs)). El formato del archivo de copia también está en el repositorio.

### Las hojas PDF dentro del archivo {#pdf-inside}

Cada archivo de copia lleva también la hoja estándar de cada monedero como PDF (sin palabras, así que puedes volver a imprimirla desde un ordenador), en
la lista opcional `attachments` de `backup.json`. Para escribir los PDF como archivos, desde la carpeta que contiene `backup.json`:

```
jq -r '.attachments[] | [.name, .data] | @tsv' backup.json | while IFS=$'\t' read -r n d; do printf %s "$d" | base64 -d > "$n"; done
```

Cualquier visor de JSON también sirve: cada entrada tiene un `name` y su `data` en Base64. Si marcaste "Include a printable words sheet" al
crear el archivo, también hay un PDF `kind: "words"`. **Ese PDF es tan secreto como las palabras: las muestra, junto con la clave
privada. Bórralo cuando termines.**

### Si se borran los datos {#cleared}

**Borrar los datos de la app, o desinstalarla, borra del teléfono todos los monederos y el desbloqueo (el PIN o la contraseña).** En Android eso es Ajustes > Apps > SimplySats > Almacenamiento > Borrar datos (o Borrar almacenamiento), o Desinstalar. Solo las
palabras, o un archivo de copia, devuelven un monedero (para un monedero de nivel 2 el archivo no contiene palabras: solo el papel puede gastar; una palabra 25 nunca está en el archivo). La copia en la nube propia de Android y la transferencia de teléfono a teléfono no llevan ningún dato de la app, por diseño (todos los dominios están
excluidos en el manifiesto), así que un teléfono nuevo empieza vacío y se restaura desde las palabras o un archivo de copia. Consulta [Restaurar e importar](#restore).

Siguiente: [Restaurar e importar](#restore).

## Restaurar e importar {#restore}

### Restaurar desde palabras {#restore-words}

Escribe las palabras de un monedero que ya tengas y elige su nivel y su número de palabras. Con las palabras y la línea de ruta, cualquier herramienta BIP 39 que acepte una ruta personalizada puede abrir tus monedas: tus palabras, la ruta `m/44'/0'/0'`, direcciones P2PKH normales, una anticipación de 20 direcciones sin usar. SimplySats no busca en otras rutas. Las palabras se comprueban contra la clave del monedero ([Qué verifica el teléfono y en qué confía](#verifies)).

### Restaurar desde un archivo de copia {#restore-file}

La configuración ofrece Restaurar desde archivo de copia. Consulta [Copias de seguridad](#backups) para saber cómo se crea y se abre el archivo, y en qué vuelve cada nivel.

**Restaurar un archivo solo añade monederos.** Nunca reemplaza ni borra un monedero que ya está en el teléfono. Un monedero del archivo que ya está aquí se omite y conserva su nombre y su nivel. Un monedero distinto se añade junto a los que tienes, hasta 100 monederos en un teléfono.

La libreta de direcciones y las notas del archivo se añaden a las tuyas; si ambas tienen la misma entrada, se queda la tuya. Una moneda congelada en el archivo también se congela en el teléfono, aunque la hayas descongelado después de crear ese archivo. Puedes descongelarla de nuevo. Un archivo más antiguo no contiene los monederos que añadiste después, así que crea un nuevo archivo de copia cuando añadas uno.

Un archivo cuyos monederos ya están todos en el teléfono aun así recupera sus monedas congeladas, notas y libreta de direcciones: no marques nada y pulsa Restaurar. Esto también funciona cuando el teléfono tiene 100 monederos.

### Observar un monedero {#watch}

SimplySats puede observar cualquier xpub de cuenta. Un monedero de solo observación recibe y muestra el saldo y no puede gastar. La hoja en papel lleva un QR de xpub que otras herramientas de observación pueden leer ([Copias de seguridad](#paper)).

### Seguridad de la restauración {#restore-gap}

Una restauración nunca va más de 20 direcciones sin usar más allá del último pago comprobado. Cuando una restauración podría pasar por alto monedas por una racha de direcciones sin usar, Inicio dice cuántas direcciones más quedan antes de ese punto. Una restauración desde palabras y una restauración desde un archivo de copia preguntan a dos operadores por cada dirección y nombran a cualquier operador que omitiera lo que otro informó; una xpub de solo observación no lo hace. Una restauración es el momento menos privado: consulta [Red y privacidad](#privacy).

### Importar desde otro monedero {#import-cash}

Tus palabras de SimplyCash no se abren como un monedero SimplySats, porque la ruta es distinta. **Importar desde otro monedero**
mueve las monedas en su lugar: deriva las claves antiguas con la derivación estándar y con la anterior a 0.0.80, escanea por Tor,
muestra lo que encontró y barre el BSV a tu monedero SimplySats, por defecto como una transacción por cada dirección antigua, cada una hacia su propia dirección de recepción sin usar, para que las direcciones antiguas nunca queden vinculadas en la cadena (o en un solo pago, si lo eliges). La importación es en un solo sentido. Los pagos hechos por una importación llevan una nota como From wallet import, part 3 of 50 ([Saldo e Historial](#history)). Las diferencias entre los dos monederos están en [Diferencias con SimplyCash](#simplycash).

### Semillas de Electrum {#electrum}

Las semillas de Electrum y ElectrumSV como monedero restaurado: detectadas y explicadas, no abiertas (la importación desde otro monedero barre sus monedas hacia aquí). Otros tipos de dirección o rutas, por ejemplo BIP 84, tampoco funcionan.

Siguiente: [Barrer una clave en papel](#sweep).

## Barrer una clave en papel {#sweep}

Barrido mueve las monedas de una clave antigua en papel a este monedero. Un barrido lee claves WIF (comprimidas o no) y claves BIP 38 (de ambos tipos), de cualquier monedero, solo monedas comprobadas. Muestra lo que se encontró, lo que está listado pero no se barre y la comisión, y te deja elegir Mantener separadas o Un solo pago. Avisa cuando la clave en papel se escribió en un teléfono con conexión.

Con Mantener separadas elegido, cada dirección antigua se barre en su propia transacción. La revisión enumera la comisión de ambas opciones y luego cada transacción con su importe, su comisión y la dirección nueva y el sello a los que paga. Nada en la cadena vincula entre sí las direcciones antiguas.

Cuando solo salieron algunas transacciones de un barrido, la app dice cuántas y por qué no salió cada una de las demás. Volver a enviar se ofrece solo donde puede ayudar. El papel o las palabras siguen a salvo hasta que cada transacción esté resuelta.

Mientras un barrido aún no está confirmado, Inicio no muestra ninguna dirección de recepción ([Recibir](#home-sweep)). Los pagos llevan una nota automática en Historial, como From paper key ([Saldo e Historial](#history)). Los barridos usan circuitos propios ([Red y privacidad](#privacy)).

Siguiente: [Red y privacidad](#privacy).

## Red y privacidad {#privacy}

### Cómo se conecta el teléfono {#connects}

- **Sin conexión en cada arranque.** Cada inicio es sin conexión: sin Tor, sin ninguna red. El último saldo comprobado se muestra con su
  antigüedad, y la dirección de recepción y el QR siguen funcionando. Todo lo que necesite la red pregunta antes "¿Conectarse?". La conexión dura
  hasta que cierras la app.
- **Tor por defecto.** Tor (Arti, el cliente en Rust del Tor Project) está integrado en la app. "Conectar sin Tor" existe
  para cuando lo necesites: apagado en cada arranque, nunca se guarda, tras una advertencia clara, y con un aviso en cada pantalla mientras está activo.
- **La xpub nunca sale del teléfono.** Las consultas van dirección por dirección, como script hashes de ElectrumX, nunca como una sola
  llamada del tipo "aquí está mi monedero".
- **Reparto.** Cada dirección se asigna a un operador mediante un hash con clave, de modo que en el uso rutinario ningún operador ve
  todo el monedero. La parte de cada operador se divide en lotes pequeños, cada uno en su propio circuito de Tor. Las difusiones, las descargas de
  encabezados, los barridos y PayMail usan circuitos propios.
- **Explorador de bloques: desactivado, y solo Tor Browser.** En un pago siempre puedes usar **Copiar ID completo**: el ID completo de la transacción va al portapapeles, marcado como privado, y sale de él después de unos dos minutos. **Abrir en el explorador** está desactivado hasta que configures tu propio explorador en el menú (**Explorador de bloques**: una dirección como `https://whatsonchain.com/tx/` (la app añade el ID de la transacción), `https://`, o `http://` para una dirección `.onion`). Entonces entrega la página a Tor Browser, y a ningún otro navegador, porque el Tor propio de la app no puede llevar la página de otra app. Si Tor Browser no está instalado, no se abre nada y se muestra la dirección para copiarla. El explorador llega a saber qué transacción consultaste y que te interesa; puede vincular varias consultas en una misma sesión de Tor Browser (usa Nueva identidad entre consultas), y una consulta poco después de un pago sugiere que lo enviaste o lo recibiste. Antes de entregar el enlace, la app comprueba que el Tor Browser instalado está firmado con el certificado del Tor Project (fijado en la app). Si no se puede confirmar, no se abre nada y se muestra la dirección para copiarla. Nada contacta con un explorador a menos que lo hayas activado y pulsado.
- **Sin registros que importen.** Los registros no contienen ninguna clave, palabra, dirección ni importe. Un id de transacción se corta a 8 caracteres, y los textos de error se conservan tal como los da el sistema.

Eliges cuántas fuentes independientes deben comprobar tus monedas en la pantalla Red. A los servidores ElectrumX públicos se les habla con el protocolo 1.4, por Tor.

### Qué aprende cada parte {#learns}

- **Un operador de consultas, uso rutinario.** Aprende: las direcciones que se le asignan (con los dos operadores integrados, cerca de la mitad), en lotes fijos de hasta 4 por ronda de una pasada, y cuándo se le preguntó. No aprende: tu dirección IP, la xpub. Cómo SimplySats cierra la brecha: Cada petición pasa por Tor, así que el operador ve una dirección de salida, no la tuya. Las direcciones se preguntan una a una como script hashes, nunca como un monedero. Un hash con clave las reparte entre operadores, y cada lote usa su propio circuito con pausas entre lotes. El momento de las peticiones aún puede sugerir que unos lotes van juntos; las pausas lo reducen y no lo eliminan. Una transacción se obtiene una vez, en el primer grupo que la enumeró, así que un operador puede ver que dos de sus grupos pertenecen a un mismo monedero. Si un operador no puede dar una transacción, se la pide al otro operador, que aprende su id.
- **Lo mismo, durante una restauración desde palabras o desde un archivo de copia.** Aprende: todas las direcciones del monedero (la restauración desde palabras y desde un archivo de copia preguntan a dos operadores por cada dirección; una xpub de solo observación no). No aprende: tu dirección IP, la xpub. Cómo SimplySats cierra la brecha: Mismos circuitos de Tor y mismos lotes. Preguntar a dos operadores es deliberado: un operador que mienta no puede ocultar monedas. El coste es que cada uno de los dos ve las direcciones, así que una restauración es el momento menos privado. Las palabras se quedan en el teléfono.
- **El segundo operador, antes de un gasto.** Aprende: las direcciones de las monedas que se van a gastar. No aprende: tu dirección IP, la xpub. Cómo SimplySats cierra la brecha: Solo se pregunta por las monedas que se gastan, en un circuito propio. Esta comprobación es lo que impide que un solo operador te dé una moneda falsa.
- **Una fuente de encabezados.** Aprende: que alguien descarga encabezados. No aprende: tus direcciones. Cómo SimplySats cierra la brecha: Los encabezados son datos públicos y no llevan ninguna dirección. La petición va en su propio circuito de Tor, y los encabezados solo se aceptan por la regla del mayor trabajo, así que una fuente no puede hacer pasar encabezados sin prueba de trabajo real. Un bloque de trabajo real de la primera fuente basta para extender la cadena, así que un pago grande merece esperar varios bloques.
- **Los servidores de difusión.** Aprenden: una transacción. No aprenden: tu dirección IP. Cómo SimplySats cierra la brecha: La difusión usa un circuito de Tor nuevo, separado de las consultas, de modo que un servidor no puede vincular la transacción con las consultas por el circuito. Los servidores de difusión son los operadores de consultas, así que un operador que también respondió a tus consultas ve cuáles de sus direcciones están en la transacción y puede deducirlo por el momento. La transacción en sí es pública por naturaleza.
- **Un host de PayMail.** Aprende: el importe, el pago, el nombre de su propio usuario. No aprende: tu dirección IP, tus otras direcciones. Cómo SimplySats cierra la brecha: PayMail funciona por Tor en su propio circuito. Sin Tor la app pregunta primero, una vez por pago, y dice claramente que el host y tu red se verán mutuamente.
- **Tu puente de retransmisión, si añades uno.** Aprende: las transacciones que envías. No aprende: tus direcciones. Cómo SimplySats cierra la brecha: Está apagado salvo que lo añadas. Pasa por Tor como todos los demás servidores. Tu propio puente es la única forma de que un servidor elegido por ti vea tus envíos.
- **Tu red móvil o Wi-Fi.** Aprende: que el teléfono usa Tor. No aprende: nada más. Cómo SimplySats cierra la brecha: Tor oculta qué servidores y qué se pregunta. "Conectar sin Tor" está apagado en cada arranque, nunca se guarda y muestra un aviso en cada pantalla mientras está activo.
- **Nosotros.** Aprendemos: nada. No hay ningún servidor nuestro. Cómo SimplySats cierra la brecha: No hay cuenta, ni analítica, ni comprobación de actualizaciones. El botón Acerca de solo entrega el enlace de versiones a tu navegador, tras preguntar; la app en sí no envía nada. Los registros no contienen ninguna clave, palabra, dirección ni importe.

El detalle de las consultas, el reparto y los circuitos está en la referencia del repositorio ([Más documentación](#docs)). Lo que el teléfono comprueba por sí mismo: [Qué verifica el teléfono y en qué confía](#verifies).

Siguiente: [Qué verifica el teléfono y en qué confía](#verifies).

## Qué verifica el teléfono y en qué confía {#verifies}

### Verificado en el teléfono {#verified}

- **Encabezados de bloque.** La app incluye un punto de control y una escalera de hashes desde el bloque génesis, y comprueba cada nuevo
  encabezado en cuanto a prueba de trabajo, enlace, regla de dificultad y reglas de tiempo. Gana la cadena con más trabajo. Un
  servidor puede ofrecer encabezados, y cada encabezado debe llevar prueba de trabajo real, pero un encabezado de una sola fuente se acepta de inmediato: el teléfono no espera a una segunda fuente ni a bloques encima. Para una cantidad grande espera varios bloques más antes de fiarte.
- **Cada depósito.** Un pago cuenta como **Comprobada** solo cuando sus bytes dan como hash su id de transacción y su prueba de Merkle
  llega a la raíz de Merkle de un encabezado que tiene el teléfono. Todo lo demás es **Informada**, se muestra más pequeño y nunca se gasta. ([Saldo e Historial](#history))
- **Cada pago que haces**, antes de que salga: la transacción firmada se compara con lo que revisaste, byte por
  byte (salidas, importes, clave de cambio, comisión, monedas), y se comprueba de nuevo en cuanto a scripts, firmas y límites de comisión. ([Enviar](#check-payment))
- **Firmas de nivel 3** (el nivel 3 está desactivado en esta versión). Cada firma del dispositivo firmante sin conexión se comprueba contra la clave que el teléfono deriva por sí mismo,
  sobre la transacción que el teléfono construyó.
- **Las palabras que escribes.** En la comprobación de la copia, al restaurar y en cada gasto desde papel, el teléfono deriva la clave de cuenta
  de lo que escribiste y la compara con la del monedero. Una palabra incorrecta o una palabra 25 incorrecta no firma nada. ([Comprueba la copia](#prove))

### Lo que se da por confiable, y cómo se limita esa confianza {#trusted}

- **Que una moneda siga sin gastar.** Nadie puede probarlo. Antes de cada gasto se pregunta a un segundo operador independiente
  por cada moneda; si dice que está gastada o no la conoce, no se firma nada (salvo que pongas el mínimo de fuentes independientes en 1: entonces una moneda sobre la que ninguna segunda fuente pudo responder necesita tu marca para ese pago).
- **Que no se ocultó ningún depósito.** Un servidor puede omitir un pago. Una restauración desde palabras y una restauración desde un archivo de copia preguntan
  a dos operadores por cada dirección y nombran a cualquier operador que omitiera lo que otro informó; una xpub de solo observación no lo hace.
- **La discreción de los servidores.** Un servidor aprende sobre qué direcciones se le pregunta. Consulta [Red y privacidad](#learns).

La lista completa de contra qué se defiende la app, y contra qué no, está en el
modelo de seguridad de la guía del repositorio ([Más documentación](#docs)).

### Otra app que cubre la pantalla {#overlay}

Algunas apps pueden dibujar sobre otras apps, y una hostil podría intentar que toques algo distinto de lo que ves. SimplySats ignora todo toque que llega mientras otra ventana lo cubre, y lo dice: «Otra app está dibujando sobre SimplySats. Ciérrala para continuar.» En Android 12 y posteriores también pide al teléfono que oculte las ventanas superpuestas de otras apps mientras SimplySats está abierto (el permiso normal HIDE_OVERLAY_WINDOWS, sin aviso), de modo que los atenuadores de pantalla, los filtros de luz azul y las burbujas de chat desaparecen mientras la usas y vuelven cuando sales. Los servicios de accesibilidad no son superposiciones y no se ven afectados. En Android 7 a 11, donde las superposiciones no se pueden ocultar, una app atenuadora de pantalla o de filtro de luz azul hace que SimplySats ignore los toques hasta que se apague esa app.

### Escanear, copiar y la retención de recepción {#scanning}

- **Luz.** Las pantallas de escaneo en un teléfono con flash tienen un botón de luz para leer un código en la oscuridad. Se apaga al salir de la pantalla, cuando la app pasa a segundo plano y cuando se bloquea.
- **Velocidad.** El tamaño de la cámara sigue al código más grande que una pantalla puede recibir. Los escaneos animados y los de Inicio empiezan pequeños y suben un escalón si nada se lee, y se pide una velocidad constante de 30 fotogramas por segundo. Un fotograma que no se lee se vuelve a intentar girado 90 grados, y cada código que muestra la app se comprueba primero con el lector propio del escáner y se dibuja de nuevo si no se pudiera leer.
- **Ahorro de batería.** El ahorro de batería ralentiza la cámara: desactívalo mientras escaneas un código en movimiento. Cuando está activado, las pantallas de escaneo y de códigos muestran una pista de una línea con un botón que abre los ajustes de ahorro de batería del teléfono.
- **Sellos.** Un sello de dirección se dibuja con al menos 48 dp de alto junto a una dirección y 96 dp de alto en la revisión de un envío o un barrido, para poder compararlo con el papel.
- **Portapapeles.** Todo lo que copia la app (una dirección, un xpub, un ID de transacción, un enlace) se marca como privado y sale del portapapeles después de unos dos minutos.
- **Retención de recepción.** Mientras la comprobación de una restauración o de una importación no ha terminado (en curso, cancelada, fallida o aplazada), no se muestra ninguna dirección de recepción: ni en Inicio, ni en la lista de recepción, ni en una hoja de copia o de impresión, ni como destino de un barrido o de un monedero propio. **Comprobar de nuevo** en Inicio vuelve a lanzar la comprobación.

## El Inkan Checker {#inkan}

El Inkan Checker es un verificador de sellos en vivo para sellos del estándar abierto de sellos Inkan (BRC-145): de cualquier clase, y los sellos de página de las páginas en papel. Escribe una clase y unos datos, o un Print ID y un número de página, y mira el sello y el código mientras escribes, para compararlos con un sello en papel o en otra pantalla.

La app dibuja los sellos de monedero, de dirección y de versión con el estándar Inkan, y cualquier verificador Inkan puede comprobar los sellos que dibuja SimplySats. El verificador de esta app y el verificador web de Inkan hacen el mismo trabajo. Está previsto en el repositorio de Inkan, en <https://github.com/RexStarBSV/Inkan>, una app Inkan Checker independiente para comprobar sellos sin un monedero. Aún no está disponible.

El sello de versión de esta app se compara en [Instalar, verificar y actualizar](#install). Sellos impresos: [Copias de seguridad](#paper).

## Notas de seguridad {#safety}

- **Borrar los datos de la app, o desinstalarla, borra del teléfono todos los monederos y el desbloqueo.** Solo tus palabras o un archivo de copia devuelven un monedero. Consulta [Si se borran los datos](#cleared).
- Nadie de este proyecto te pedirá jamás tus palabras de recuperación, tus claves ni tu PIN.
- Nadie puede recuperar unas palabras perdidas, y los pagos no se pueden revertir. Revisa cada dirección y cada importe antes de enviar, guarda a salvo la copia en papel y prueba tu restauración con una cantidad pequeña antes de fiarte de ella.
- En el desbloqueo, cada intento fallido con tu PIN o contraseña espera más que el anterior.
- Un `backup.json` descifrado y un PDF de palabras son tan secretos como las palabras: bórralos cuando termines ([Abre tu archivo de copia](#open-file)).
- Escribe una clave en papel solo en un teléfono de confianza: el barrido avisa cuando se escribió en un teléfono con conexión ([Barrer una clave en papel](#sweep)).
- La app avisa, y se niega a crear monederos, aceptar palabras o claves, o gastar, cuando detecta que se ejecuta dentro de un clonador o de una app de espacio virtual (un monedero existente aún puede mostrarse, copiarse y borrarse); en otro espacio de usuario (un segundo usuario, un perfil de trabajo, Carpeta segura) solo lo dice y no se niega a nada.
- Lo que la app recopila está escrito en el aviso de privacidad del repositorio: nada.

Relacionado: [Sin garantía y tu responsabilidad](#warranty) y [Informar de un problema de seguridad](#security-report).

## Instalar, verificar y actualizar {#install}

SimplySats es una app de Android (Android 7.0 o posterior; el nivel 1 necesita Android 11 o posterior). Se publica en la página de versiones del repositorio (https://github.com/RexStarBSV/SimplySats/releases) como
`simplysats-universal.apk` (teléfonos: un archivo para arm64-v8a y armeabi-v7a) y `simplysats-emulator-x86_64.apk`
(**solo para emuladores, no para teléfonos**). La página enumera el SHA-256 de cada APK y lleva su **sello de versión** del estándar abierto de sellos Inkan (BRC-145).

### Antes de instalar {#before-install}

Antes de instalar, en un ordenador:

1. Descarga `simplysats-universal.apk`. Usa el archivo x86_64 solo dentro de un emulador.
2. Calcula su SHA-256 y compáralo con la página de la versión:
   - Linux: `sha256sum <file>.apk`
   - macOS: `shasum -a 256 <file>.apk`
   - Windows: `certutil -hashfile <file>.apk SHA256`
3. Compara el código `ik1` completo del sello de versión (`ik1` y 64 dígitos hexadecimales más). La versión lleva un archivo auxiliar (`<apk>.inkan.json`)
   y la imagen del sello (`<apk>.inkan.png`). El sello se calcula a partir del SHA-256 del APK. La imagen y el
   `short_code` más corto del archivo auxiliar son etiquetas para reconocer un archivo, nunca una comprobación: contienen pocos bits, y alguien que pueda
   probar a fuerza bruta un archivo modificado podría hacer uno que coincida. El SHA-256 (paso 2) y el código completo son la comprobación real. Un verificador
   Inkan recalcula el sello a partir del archivo descargado: el [verificador web](https://rexstarbsv.github.io/Inkan/web/inkan-verify.html)
   funciona en un navegador y no necesita cuenta (consulta [El Inkan Checker](#inkan)).
4. Comprueba el certificado de firma: ejecuta `apksigner verify --print-certs simplysats-universal.apk` (`apksigner` está en la carpeta build-tools del SDK
   de Android, que normalmente no está en el PATH). La línea `Signer #1 certificate SHA-256 digest` debe ser igual a
   la línea de `releases/signing-certificate.sha256.txt` en este repositorio, en la etiqueta de la versión. Ese archivo es el único valor
   que se guarda aparte de la página de la versión y no cambia de una versión a otra, así que quien pueda reemplazar los
   archivos de la página de la versión tampoco puede cambiarlo. Si el archivo aún no contiene ningún valor, ninguna versión se ha firmado con la clave.

Nadie de este proyecto te pedirá jamás tus palabras de recuperación, tus claves ni tu PIN.

Un bloqueo de la app (PIN o contraseña) cubre todos los monederos del teléfono. La 25.ª palabra opcional de un monedero y la contraseña de cada archivo de copia son secretos aparte, cada uno el suyo.

El bloqueo: una regla para todos los monederos, también los de solo observación: un PIN de 10 o más dígitos o una contraseña de 8 o más caracteres. Un bloqueo más corto de una versión anterior sigue abriendo la app, y luego la app pide uno nuevo antes de continuar (los datos del monedero no se tocan). PIN o contraseña incorrectos: los primeros 4 intentos son gratis, luego la espera se duplica desde 1 segundo hasta 5 minutos. Nunca se borra nada. La tabla completa está en el modelo de seguridad de la guía del repositorio ([Más documentación](#docs)).

La app también se bloquea sola cuando está delante, desbloqueada, durante 5 minutos sin un toque ni una pulsación de tecla. Menú > Bloqueo automático lo fija en 1, 2, 5, 10 o 15 minutos; no existe «nunca». Un código QR en movimiento o un escaneo en curso no cuenta como uso, y un pago que se está enviando o un archivo de copia que se está escribiendo terminan antes del bloqueo, durante 5 minutos más como máximo.

### Después de instalar {#after-install}

Tras instalar, Más > Acerca de y licencias muestra el nombre del paquete (debe ser
`io.github.rexstarbsv.simplysats`; la Información de la app de Android no lo muestra), el nombre y el código de versión, el
SHA-256 del archivo de la app instalada, su código de sello y su sello, el SHA-256 del certificado de firma y el commit de origen. Una app manipulada,
o una copia de ella, puede mentir sobre sí misma, así que la comprobación fuerte es la del ordenador, antes de instalar. La app
también avisa, y se niega a crear monederos, aceptar palabras o claves, o gastar, cuando detecta que se ejecuta dentro de un clonador o de una
app de espacio virtual (un monedero existente aún puede mostrarse, copiarse y borrarse); en otro espacio de usuario (un segundo usuario, un
perfil de trabajo, Carpeta segura) solo lo dice y no se niega a nada. Una imitación con otro nombre de paquete no se puede ver
desde dentro (la app no pide el permiso para listar otras apps), así que solo las comprobaciones anteriores la detectan.

Permisos: `INTERNET` (solo se usa después de conectarte), `CAMERA` (escanear códigos QR), `ACCESS_NETWORK_STATE` (un permiso normal:
permite que la app pregunte al teléfono si hay alguna red conectada, para distinguir "sin red" de "Tor está bloqueado"; no lee nada más
y no envía nada) los permisos biométricos de la biblioteca de huella digital y `io.github.rexstarbsv.simplysats.DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION` (un permiso de firma de la biblioteca androidx.core que protege los receptores propios de la app). Además usa el permiso normal `HIDE_OVERLAY_WINDOWS` (sin aviso): desde Android 12 pide al teléfono que oculte las ventanas superpuestas de otras apps mientras SimplySats está abierta. La app también consulta solo los dos nombres de paquete de Tor Browser (una consulta de paquetes, no un permiso) para saber si Tor Browser está instalado; no puede ver ninguna otra app. La versión de lanzamiento falla con cualquier otro permiso.

### Actualizar {#updating}

¿Ya usas una versión anterior? Instala el nuevo APK ENCIMA de la app antigua y toca Actualizar. NO la desinstales antes y NO borres sus datos: cualquiera de las dos cosas borra todos los monederos del teléfono, y solo tus palabras de recuperación los devuelven ([Notas de seguridad](#safety)). Cuando llegue una beta nueva, la encuentras en Más > Acerca de, o sigue las versiones publicadas del repositorio. La versión, el commit de origen, el SHA-256 del certificado de firma y los códigos de sello (`ik1`) de una versión están en su página de versión de GitHub
y, con la versión siguiente, en `releases/<version>/`. Un árbol etiquetado no puede contener sus propios hashes.

La imagen del sello y el código corto son solo etiquetas; el SHA-256 y el código completo son la comprobación. Los registros de cada versión (archivos de sello, `SHA256SUMS`, huella del certificado) están en la carpeta `releases/` del repositorio.

### Compilaciones {#builds}

La compilación es reproducible: ninguna hora de compilación entra en el APK, las dependencias están fijadas, y dos compilaciones limpias del mismo commit dan el mismo APK sin firmar. La biblioteca de Tor está integrada en la app, y una compilación sin una biblioteca de Tor completa falla; nunca produce una app que funcione sin Tor. Los pasos de compilación están en el repositorio (https://github.com/RexStarBSV/SimplySats). `gold/` contiene vectores de prueba congelados que ejecuta cada compilación, y `gold/FORMAT-LEDGER.md` enumera cada formato que escribe el teléfono. Una versión de formato nunca se redefine; un cambio es una versión nueva, y cada versión debe seguir abriendo todas las antiguas. Las constantes de restauración (`m/44'/0'/0'`, cadenas 0 y 1, P2PKH, claves comprimidas, versión de dirección `0x00`, límite de brecha 20) nunca pueden cambiarse.

## Funciona con otros monederos {#interop}

Lo que se sabe que funciona, cada cosa con el lugar donde se describe. Nada de esto nombra un monedero concreto como capaz de abrir palabras de SimplySats: eso solo se afirma tras una prueba práctica.

- **Cualquier herramienta BIP 39 que acepte una ruta personalizada.** Tus palabras, la ruta `m/44'/0'/0'`, direcciones P2PKH normales, una anticipación de 20 direcciones sin usar. SimplySats no busca en otras rutas. Consulta [Restaurar e importar](#restore-words).
- **SimplyCash, en un solo sentido.** Sus monedas pasan a un monedero SimplySats, con ambas derivaciones escaneadas. Consulta [Importar desde otro monedero](#import-cash).
- **Palabras de Electrum y ElectrumSV, en un solo sentido.** Las palabras del tipo estándar (Electrum 2 y posteriores, ElectrumSV), con su extensión de semilla si la tienen, y las palabras antiguas de Electrum 1.x se leen en Más > Importar desde otro monedero, y sus monedas se barren hacia un monedero SimplySats. Las palabras de Electrum segwit y de dos factores no se leen. Una frase que encaja con dos tipos de monedero se busca de ambas maneras y tú eliges. Consulta [Importar desde otro monedero](#import-cash).
- **Otros monederos BIP 39, en un solo sentido.** Sus palabras en `m/44'/0'/0'`, `m/44'/236'/0'`, `m/44'/145'/0'` o una ruta que escribas, barridas de la misma manera.
- **Claves en papel de cualquier monedero.** Un barrido lee claves WIF (comprimidas o no) y claves BIP 38 (de ambos tipos). Consulta [Barrer una clave en papel](#sweep).
- **PayMail, solo envío.** Destinos de pago (BRC-28) y pagos BEEF (BRC-70), comprobados contra cuatro hosts públicos el 2026-12-06 sin enviar ningún pago (consulta [Estándares BRC usados](#brc)). No se admite recibir por PayMail. Consulta [Enviar](#paymail).
- **Enlaces y códigos QR `bitcoin:` (BIP 21).** Abren Enviar con la dirección y el importe ya rellenados. Consulta [Enviar](#send).
- **Un dispositivo firmante sin conexión.** Cualquier firmante sin conexión que hable el formato de comunicación de firmante en frío, llevado por QR animado (BRC-225). El nivel 3 está desactivado en las versiones de lanzamiento. Consulta [Los tres niveles de frío](#levels).
- **Solo observación.** La hoja en papel lleva un QR de xpub que otras herramientas de observación pueden leer, y SimplySats puede observar cualquier xpub de cuenta. Consulta [Copias de seguridad](#paper) y [Observar un monedero](#watch).
- **Servidores ElectrumX públicos.** Protocolo 1.4, por Tor. Consulta [Red y privacidad](#privacy).
- **Sellos Inkan (BRC-145).** Cualquier verificador Inkan puede comprobar los sellos que dibuja SimplySats. Consulta [El Inkan Checker](#inkan).

Se sabe que no funcionan:

- Las semillas de Electrum y ElectrumSV como monedero restaurado: detectadas y explicadas, no abiertas (la importación desde otro monedero barre sus monedas hacia aquí; véase [Semillas de Electrum](#electrum)).
- Apps BRC-100.
- Otros tipos de dirección o rutas, por ejemplo BIP 84.
- Recibir por PayMail.
- Atomic BEEF (BRC-95).

## Estándares BRC usados {#brc}

Un BRC es un Bitcoin Request for Comments: las especificaciones abiertas del ecosistema BSV, mantenidas en el [repositorio de BRCs](https://github.com/bsv-blockchain/BRCs). Los estados reflejan el código de esta versión.

En el estado, AUTHORED significa que el autor de este monedero escribió el estándar; IMPLEMENTED y PARTIAL indican cuánto de él hace el código.

- **BRC-10: Merkle proof standardised format.** Usa la forma de la prueba (índice, nodos hermanos, destino) para comprobar un pago contra un encabezado de bloque; la prueba se construye a partir de la rama de Merkle que envía un servidor Electrum, y el JSON BRC-10 de un indexador no se lee. Estado: PARTIAL: solo la forma de la prueba y su comprobación. Dónde: `core/.../Tsc.kt`.
- **BRC-28: Paymail Payment Destinations.** Pregunta a un host de PayMail adónde enviar, para el envío por PayMail; a un host con solo el destino básico se le paga únicamente a una dirección simple. Estado: PARTIAL: solo el lado del remitente; una sola sonda en vivo de solo lectura por Tor llegó a cuatro hosts públicos (ver abajo), sin enviar ningún pago. Dónde: `core/.../paymail/PayMail.kt`.
- **BRC-62: Background Evaluation Extended Format (BEEF) Transactions.** Construye el BEEF que se entrega a un host de PayMail; la app no lee BEEF entrante (el lector existe solo para pruebas). Estado: PARTIAL: solo construye. Dónde: `core/.../Beef.kt`, `paymail/PaymentBeef.kt`.
- **BRC-70: Paymail Receive BEEF.** Envía un pago a un host de PayMail como BEEF. Estado: PARTIAL: solo el lado del remitente; una sola sonda en vivo de solo lectura por Tor llegó a cuatro hosts públicos (ver abajo), sin enviar ningún pago. Dónde: `core/.../paymail/PaymentBeef.kt`.
- **BRC-74: BSV Unified Merkle Path (BUMP) Format.** Construye las pruebas de Merkle dentro del BEEF y comprueba cada una contra un encabezado que tiene el teléfono antes de enviarla; el lector existe solo para pruebas. Estado: PARTIAL: construye y comprueba; la app no lee ninguna. Dónde: `core/.../Bump.kt`.
- **BRC-145: Registry-Free Typed Content Anchor with On-Chain Code Provenance.** Dibuja los sellos de monedero, de dirección y de versión (Inkan). Estado: AUTHORED; capa de anclaje IMPLEMENTED, comprobada contra los vectores del estándar. Dónde: `inkan/`, `core/.../data/InkanSeals.kt`.
- **BRC-221: Deterministic, Order-Independent Coin Selection for Privacy Wallets.** Elige qué monedas gastar, de la misma forma en todos los dispositivos. Estado: AUTHORED; IMPLEMENTED, comprobada contra los vectores del estándar. Dónde: `core/.../CoinSelection.kt`.
- **BRC-225: Animated-QR Air-Gap Transport for Arbitrary Payloads.** Lleva un envío al dispositivo firmante sin conexión y la firma de vuelta. Estado: AUTHORED; IMPLEMENTED (dibuja fotogramas de 160 bytes, lee cualquier tamaño). Dónde: `core/.../signer/AnimatedQr.kt`.

PayMail contra hosts reales: el 2026-12-06 una sonda puntual, de participación voluntaria, ejecutó el cliente PayMail de producción por Tor contra los hosts públicos simply.cash, relayx.io, twetch.com y handcash.io, usando alias inventados. Leyó el documento de capacidades y el registro SRV de cada host y pidió un destino de pago. Tres hosts (simply.cash, relayx.io, handcash.io) respondieron con un claro "not found" o "bad request" para el alias desconocido, y el cliente informó de cada uno como un rechazo tipificado; twetch.com sirvió una página web en lugar de un documento PayMail y la consulta terminó en un rechazo tipificado. Cada petición pasó por Tor sin ninguna conexión directa. Lo que no se probó en vivo: ninguna petición firmada, la validación del remitente, la consulta de clave pública, recibir una transacción o un BEEF, el camino de éxito para un alias existente, las redirecciones (ningún host redirigió, así que esas reglas solo están cubiertas por pruebas unitarias), los hosts onion y los fallos de TLS. No se envió dinero. Los hosts cambian, así que esto es una observación fechada, no una garantía de que algún host acepte un pago. La sonda es `LivePayMailProof` en `core/src/test/.../paymail/` y solo se ejecuta cuando se pide (`SIMPLYSATS_LIVE=1`); no forma parte de la ejecución normal de pruebas. El segundo resolvedor DNS sobre HTTPS (Quad9) responde sin indicar la longitud; ese camino está cubierto por pruebas unitarias, no por una ejecución en vivo.

No se admiten, aunque las especificaciones existen: BRC-100 (la interfaz de monedero para apps, consulta [Qué no es](#is-not)), BRC-95 (Atomic BEEF: los pagos se envían como BEEF simple) y BRC-30 (formato extendido, eliminado del código).

## Diferencias con SimplyCash {#simplycash}

SimplyCash era un monedero BSV de Simply Cash Limited, publicado bajo la licencia MIT. Tenía una forma corta y clara: un
saldo, un QR de recepción grande, un menú pequeño y un flujo de monedero frío entre dos teléfonos. Su último cambio de código fue el
2020-08-19 UTC (commit `773d541`; el código fuente dice versión 0.0.99, su última versión etiquetada es v0.0.98), hace más de seis años, y su pila (Ionic 3, Angular 5,
Cordova Android 8.1) ya no puede publicarse en el Android actual. Además dependía de su propio servidor de sincronización. SimplySats existe
para dar a esa forma un hogar mantenido y rediseñado para el almacenamiento en frío de BSV. Se conservan las pantallas, el diseño, la navegación y el
flujo. El código no: SimplySats está escrito de nuevo en Kotlin, y no se distribuye ningún archivo de código, hoja de estilos, imagen ni cadena de texto del original.

- **Mantenimiento.** SimplyCash (última línea de versión 0.0.99): Último cambio de código 2020-08-19 UTC; última versión etiquetada v0.0.98. SimplySats: Mantenido.
- **Pila de la app.** SimplyCash: Ionic 3, Angular 5, Cordova (claves en una vista web). SimplySats: Kotlin nativo y Jetpack Compose.
- **Datos de la cadena.** SimplyCash: Su propio servidor de sincronización; la xpub del monedero se le enviaba al conectar. SimplySats: Servidores ElectrumX públicos de distintos operadores, por Tor; la xpub nunca sale del teléfono.
- **Saldo.** SimplyCash: Tal como lo informa el servidor. SimplySats: Comprobado en el teléfono contra encabezados de bloque verificados.
- **Red.** SimplyCash: Directa. SimplySats: Sin conexión en cada arranque, Tor por defecto.
- **Ruta de derivación.** SimplyCash: `m/44'/145'/0'`, campo de ruta de texto libre, una derivación no estándar antes de 0.0.80. SimplySats: `m/44'/0'/0'` para siempre, sin campo de ruta.
- **Paso de copia.** SimplyCash: El monedero se creaba en silencio y podía recibir de inmediato. SimplySats: Cada palabra escrita de nuevo antes de la primera recepción.
- **Palabra 25.** SimplyCash: Guardada junto a las palabras. SimplySats: Nunca se guarda.
- **Claves en reposo.** SimplyCash: Clave tomada directamente de la contraseña, sin sal, sin comprobación de integridad; una clave constante cuando la protección estaba apagada. SimplySats: Argon2id más el hardware seguro del teléfono; sin "protección apagada".
- **Almacenamiento en frío.** SimplyCash: Un segundo teléfono con la app. SimplySats: Papel (nivel 2) o un dispositivo firmante sin conexión compatible (nivel 3).
- **Seguridad de la restauración.** SimplyCash: Sin límite de direcciones sin usar. SimplySats: Nunca más de 20 direcciones sin usar más allá del último pago comprobado.
- **Copia cifrada.** SimplyCash: Ninguna. SimplySats: Un archivo age, legible en cualquier ordenador.
- **Claves en papel.** SimplyCash: Barrido. SimplySats: Barrido de WIF y BIP 38 (de ambos tipos), solo monedas comprobadas.
- **PayMail.** SimplyCash: Enviar y recibir (`handle@simply.cash`). SimplySats: Solo enviar, sin alias.
- **Eliminado.** De SimplySats: Pagos de comerciante (BIP 270), contactos y notas, exportación de la clave privada, compartir en redes sociales, envío rápido desde el portapapeles, enlaces a exploradores de bloques activados por defecto (ahora existe un Abrir en el explorador opcional y desactivado por defecto, véase Red y privacidad), anuncios y avisos de actualización, notificaciones, la fuente automática de precio en moneda local (puedes escribir tu propia cotización en su lugar), iOS.

Para traer tus monedas de SimplyCash, consulta [Importar desde otro monedero](#import-cash).

Tema: cada instalación empieza en Oscuro. El menú, luego Tema, ofrece Igual que el teléfono, Claro y Oscuro, y la app recuerda tu elección. Android tiene un tema oscuro para todo el teléfono solo desde Android 10, así que en Android 7, 8 y 9 Igual que el teléfono muestra siempre el tema claro. Borrar los datos de la app devuelve la opción a Oscuro.

Copiar y pegar: una pulsación larga copia un código de sello (el código completo), una dirección mostrada (la dirección completa), un nombre PayMail o el código de una solicitud de pago (el enlace de pago). Una pulsación larga en un sello ampliado ofrece Copiar código, Compartir imagen y Guardar imagen, un PNG con el código corto como nombre y sin metadatos. Pegar funciona en los campos públicos (xpub, Inkan Checker, libreta de direcciones, PayMail, dirección de envío e importes) y está bloqueado en las palabras de recuperación, las claves privadas y las contraseñas. Un importe en BSV con más de 8 decimales se rechaza. El punto es la marca decimal; una coma solo agrupa miles (1,000) y cualquier otra coma se rechaza.

## Idiomas {#languages}

La app está en inglés, alemán, español, francés, japonés, portugués, ruso y chino (simplificado). Las
traducciones son nuevas, y la app lo dice. Las palabras BIP 39 de un monedero nuevo son siempre en inglés. Este manual sigue el idioma de la app y recurre al inglés si falta. Para informar de un problema de traducción o corregirlo, consulta la página de traducciones del repositorio ([Más documentación](#docs)).

## Informar de un problema de seguridad {#security-report}

Informa de los problemas de seguridad de forma privada, mediante el informe privado de vulnerabilidades de GitHub en este repositorio
(Security, luego Report a vulnerability). Si no puedes usarlo, escribe a **SimplySats@protonmail.com** (o al autor en
**RexStarBSV@protonmail.com**). No abras una incidencia pública para un problema de seguridad. Incluye la versión o el
commit, lo que encontraste y cómo reproducirlo. Nunca envíes tus palabras, tus claves ni un archivo de copia que contenga monedas reales.
El repositorio tiene una página con la política de seguridad.

## Sin garantía y tu responsabilidad {#warranty}

SimplySats es software libre que se ofrece tal como está, sin garantía de ningún tipo, como dice la licencia MIT. Eres
responsable de tus palabras de recuperación, tu contraseña y tus pagos. Nadie puede recuperar unas palabras perdidas, y los
pagos no se pueden revertir. Revisa cada dirección y cada importe antes de enviar, guarda a salvo la copia en papel, prueba tu
restauración con una cantidad pequeña antes de fiarte de ella, y lee lo que la app no hace en el
modelo de seguridad. La app muestra el mismo aviso en Más. Lo que la app recopila está
escrito en el aviso de privacidad: nada. Consulta también [Notas de seguridad](#safety).

## Créditos y licencias {#credits}

SimplySats se publica bajo la **licencia MIT**, con dos líneas de derechos de autor:

```
Copyright (c) 2018 Simply Cash Limited
Copyright (c) 2026 RexStarBSV
```

- **SimplyCash** (MIT, Copyright (c) 2018 Simply Cash Limited): SimplySats es una bifurcación y un rediseño de él. El diseño de pantallas
  y el flujo se basan en el monedero Simply Cash. "Simply Cash" y "SimplyCash" son nombres de su propietario, usados aquí solo para
  indicar de dónde viene el diseño. No se usa ningún arte de marca, id de app ni clave de firma del original.
- **El estándar abierto de sellos Inkan (BRC-145)**: el motor en Kotlin se incluye sin cambios en `inkan/` bajo la Apache
  License 2.0, con su LICENSE y NOTICE. Sus vectores de conformidad son CC0. No se usa la marca Inkan.
- **age** v1.2.1 (filippo.io/age, BSD-3-Clause): la herramienta de descifrado incluida, compilada desde el código fuente, con su licencia en
  `app/src/main/assets/decrypt/AGE-LICENSE.txt` y las licencias del código Go compilado en ella en `GO-LICENSES.txt`.
- **Arti** (el Tor Project, MIT OR Apache-2.0) y cada crate al que se enlaza, cada uno bajo su propia licencia; la lista y cada
  texto están en THIRD-PARTY-NOTICES, generado a partir de `tor-shim/Cargo.lock` por `tools/third_party_notices.py`.
- **Bouncy Castle** (licencia de estilo MIT); **AndroidX, Jetpack Compose, CameraX, Kotlin, kotlinx.coroutines, ZXing**
  (Apache-2.0); **desugar_jdk_libs** (GPL-2.0 con la Classpath Exception); **libyuv** dentro de CameraX (BSD-3-Clause).
- **La lista de palabras BIP 39 en inglés**, de python-mnemonic (MIT, Pavol Rusnak), y **las otras nueve listas oficiales de palabras
  BIP 39** de bitcoin/bips (MIT), leídas solo por la importación desde otro monedero. **La lista de palabras de Electrum 1.x** (1626 palabras, MIT, Copyright (C) 2011 thomasv@gitorious), de Electrum, leída solo por esa importación para las frases antiguas de Electrum.
- **hbgnostic/simplycash-recovery** (MIT): la disposición de claves de SimplyCash, incluida la derivación anterior a 0.0.80 y la
  clave de identidad en `/2/0`, se contrastó con su documentación y su código. Ningún código suyo está en SimplySats.

La lista completa de avisos de terceros está en NOTICE, los textos de licencia están en THIRD-PARTY-NOTICES,
y la app lleva ambos archivos con LICENSE: Más > Acerca de y licencias los muestra al tocar las líneas de la licencia y de las bibliotecas.

## Más documentación {#docs}

El repositorio está en https://github.com/RexStarBSV/SimplySats. Su carpeta docs contiene la guía de usuario completa y la referencia técnica.

- Hoja de ruta de gobernanza: quién mantiene SimplySats hoy y cómo se pretende repartir el control.
- Guía de usuario: instalar, actualizar y migrar, primeros pasos, crear un monedero, cambiar el nivel de un monedero, recibir, tu saldo, enviar, mis monedas están retenidas,
  gastar desde papel, dispositivo firmante sin conexión (desactivado en esta versión),
  copias de seguridad, leer tu copia en papel, Inkan Checker, restaurar, importar un monedero, barrer una clave en papel,
  importar desde otro monedero, red,
  idiomas, modelo de seguridad,
  solución de problemas y preguntas frecuentes.
- Referencia técnica: claves y rutas, encabezados,
  pruebas y estados, consultas y privacidad,
  reglas de brecha, gastar,
  formato del archivo de copia, formato de comunicación del nivel 3 (desactivado en esta versión),
  formatos de almacenamiento, vectores gold,
  compilación y versiones, mantenimiento.

Volver al principio: [Contenido](#contents).
