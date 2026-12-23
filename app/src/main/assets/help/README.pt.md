# SimplySats {#top}

Use este manual pelo celular: ele segue a ordem em que você vai usar o app. Toque em um link para ir a uma seção
relacionada e na seta de voltar para retornar de onde você estava.

## Conteúdo {#contents}

1. [O que o SimplySats é e o que não é](#about)
2. [Os três níveis de frio](#levels)
3. [Primeiros passos](#start)
4. [Receber](#receive)
5. [Enviar](#send)
6. [Saldo e Histórico](#history)
7. [Backups](#backups)
8. [Restaurar e importar](#restore)
9. [Varredura de uma chave de papel](#sweep)
10. [Rede e privacidade](#privacy)
11. [O que o celular verifica e no que ele confia](#verifies)
12. [O Inkan Checker](#inkan)
13. [Notas de segurança](#safety)
14. [Instalar, verificar e atualizar](#install)
15. [Funciona com outras carteiras](#interop)
16. [Padrões BRC usados](#brc)
17. [Diferenças em relação ao SimplyCash](#simplycash)
18. [Idiomas](#languages)
19. [Como relatar um problema de segurança](#security-report)
20. [Sem garantia, e a sua responsabilidade](#warranty)
21. [Créditos e licenças](#credits)
22. [Mais documentação](#docs)

## O que o SimplySats é e o que não é {#about}

**Beta.** O SimplySats é uma versão candidata para testes. Use apenas valores pequenos, guarde suas palavras de
recuperação no papel e faça um teste de restauração antes de confiar mais a ele.

**Já usa uma versão anterior? Instale o novo APK POR CIMA do app antigo e toque em Atualizar. NÃO desinstale antes,
e NÃO limpe os dados dele: qualquer uma das duas ações apaga todas as carteiras do celular, e só as suas palavras de recuperação as trazem de volta.**
Passos: [Instalar, verificar e atualizar](#install).

Auditorias e relatos de erros são bem-vindos. Abra uma issue para um erro. Para um problema de segurança, siga
[Como relatar um problema de segurança](#security-report) em vez de abrir uma issue pública.

**Uma carteira Android simples para guardar BSV em armazenamento a frio.** Suas palavras de backup restauram todas as moedas. O celular
pode ser somente observação: ele recebe e mostra o saldo, enquanto as chaves ficam no papel ou em um dispositivo offline separado.
Os depósitos são comprovados no celular contra cabeçalhos de bloco que ele mesmo confere. As consultas passam pelo Tor, distribuídas entre servidores
públicos de operadores diferentes, e a sua chave pública estendida (xpub) nunca sai do celular.

O SimplySats é um fork mantido e redesenhado da [carteira SimplyCash](https://github.com/simplycash/simplycashwallet)
(MIT). O SimplyCash não é mantido há mais de seis anos: sua última alteração de código foi em 2020-08-19 UTC (commit
`773d541` no branch principal; o código-fonte diz versão 0.0.99, e a última versão com tag é a v0.0.98). O app dele também dependia de um servidor de sincronização próprio. O SimplySats mantém a
forma simples que tornou o SimplyCash bom, reconstrói tudo de forma nativa para Android e não precisa de servidor próprio: ele consulta
servidores públicos pelo Tor e comprova cada depósito no celular. O SimplySats é um projeto independente. Não é afiliado nem endossado pela
Simply Cash Limited. Ele nasceu do código-fonte do SimplyCash, licenciado sob MIT, e o aviso de direitos autorais foi mantido. Não é produzido pelo Tor Project e não conta com nenhuma garantia dele. Os servidores embutidos (GorillaPool e
Satoshi.io) são servidores públicos de terceiros, sem acordo com este projeto, e podem parar de atender a qualquer momento. Mais sobre as diferenças: [Diferenças em relação ao SimplyCash](#simplycash).

Gratuito, código aberto sob a licença MIT, somente BSV. Por RexStarBSV. As licenças estão em [Créditos e licenças](#credits).

### O que ele é {#is}

**É** uma carteira pequena para manter BSV seguro por anos e fazer pagamentos simples:

- um saldo comprovado, um código QR de recebimento, envio, histórico, varredura ([Receber](#receive), [Enviar](#send), [Saldo e Histórico](#history), [Varredura de uma chave de papel](#sweep));
- várias carteiras por celular, cada uma com suas próprias palavras, sua própria verificação de backup e seu próprio selo, para que nunca sejam confundidas;
- 24 palavras BIP 39 por padrão (12 como opção), com uma 25ª palavra opcional;
- um só caminho de derivação para a vida toda, `m/44'/0'/0'`, de modo que qualquer ferramenta BIP 39 que aceite um caminho personalizado possa abrir suas moedas
  sem o SimplySats ([Restaurar e importar](#restore));
- uma verificação de backup antes do primeiro recebimento: você digita todas as palavras de volta, e nenhum endereço aparece até que elas coincidam ([Primeiros passos](#start));
- varreduras de chaves de papel antigas (WIF e BIP 38) e uma importação em um só sentido das moedas de outras carteiras (SimplyCash, outras palavras BIP 39, Electrum e ElectrumSV, o antigo Electrum 1.x);
- envio por PayMail;
- uma cotação opcional que você mesmo digita, mostrada como um segundo valor ao lado dos seus valores (apenas exibição; o SimplySats nunca consulta um preço);
- um arquivo de backup criptografado no formato aberto [age](https://age-encryption.org), que qualquer computador abre com a
  ferramenta de descriptografia incluída, e uma folha de backup em papel para imprimir ([Backups](#backups)).

### O que ele não é {#is-not}

**Não é:**

- uma carteira para tokens ou ordinais (saídas de 1 satoshi nunca são gastas, então um ordinal enviado a você não é queimado como taxa);
- uma carteira de apps BRC-100: ele não se conecta a nenhum app;
- um receptor PayMail: ele não tem handle;
- uma carteira de hardware: um celular mantido offline não tem chip seguro;
- uma carteira BCH ou BTC. O SimplySats aceita somente BSV: nenhuma outra rede, formato de endereço, saldo, escaneamento ou varredura.

Não há contas, e-mail, análises de uso, relatório de falhas, aviso ou consulta de atualização, taxa nem
ativação paga. Para achar novas versões: Mais > Sobre e licenças, ou acompanhe as versões do repositório. Não existe servidor nosso, e você também não precisa rodar um nó nem um servidor. Veja [Rede e privacidade](#privacy).

## Os três níveis de frio {#levels}

Você escolhe um nível para cada carteira quando a cria. O app mostra na tela o nível da carteira. Mais tarde, uma carteira pode passar para um nível mais frio sem mover moedas nem mudar endereços: Mais > Mudar nível de frio.

- **1. Celular.** As chaves ficam no celular, trancadas com o seu PIN ou senha e com o hardware seguro do celular. Palavras no papel. Não é frio. Quem tomar conta deste celular pode gastar. É o mais simples de usar. Exige Android 11 ou mais recente e um bloqueio forte: uma senha de 8 ou mais caracteres ou um PIN de 10 ou mais dígitos.
- **2. Papel.** As chaves ficam no papel. As palavras são geradas no celular, mostradas uma só vez e digitadas de volta para a verificação de backup; depois o celular guarda apenas a chave pública da conta (xpub). Este celular não pode gastar. Para gastar, você digita suas palavras, com todos os rádios desligados, para um pagamento. Veja [Enviar a partir do papel](#send-paper).
- **3. Dispositivo assinador offline.** As chaves ficam em um dispositivo offline separado que roda um assinador offline compatível. O celular guarda a xpub. Os gastos são assinados no seu dispositivo offline. Um celular mantido offline afasta suas palavras da internet, mas não tem um chip seguro como uma carteira de hardware dedicada. Os pagamentos vão e voltam por código QR animado.

O nível 3 está desligado por enquanto: as versões de lançamento mostram a opção esmaecida e desativada, com "Ainda não disponível". A
documentação dele continua neste repositório para que possa ser auditada junto com o código, veja [Mais documentação](#docs).

Os níveis 2 e 3 funcionam no Android 7.0 e mais recente. O nível 1 mantém chaves que podem gastar no celular, por isso exige a proteção de chaves mais forte do Android 11 e mais recente. Versões mais antigas não a têm, e celulares mais antigos muitas vezes não têm chip seguro. Em um celular com Android 10 ou mais antigo, o app avisa quando você cria ou restaura uma carteira: o nível 1 aparece em cinza e o nível 2 já vem escolhido. Um arquivo de backup feito em um celular mais novo ainda abre nele, e as carteiras de nível 2 e só de observação são restauradas; as de nível 1 ficam de fora, e cada uma pode ser restaurada no nível 2 digitando as palavras dela a partir do papel.

Próximo: [Primeiros passos](#start).

## Primeiros passos {#start}

### Configurar uma carteira {#setup}

A configuração oferece cinco formas de começar: uma carteira nova, restaurar a partir das palavras, importar de outra carteira, restaurar a partir de um arquivo de backup ou observar uma carteira pela sua chave pública. Nada pode receber dinheiro até que o backup seja comprovado. Escolha primeiro o nível: [Os três níveis de frio](#levels). Para trazer uma carteira que você já tem, vá a [Restaurar e importar](#restore).

### Suas palavras {#words}

As 24 palavras de uma carteira nova são mostradas uma só vez, com a linha do caminho e um selo. Você as escreve no papel. Em um celular de verdade, esta tela bloqueia capturas de tela. As palavras BIP 39 de uma carteira nova são sempre em inglês. Uma carteira nova também pode ter uma 25ª palavra opcional. Escreva a linha do caminho abaixo das palavras: veja [Backups](#backups).

### Comprove o backup {#prove}

Você digita todas as palavras de volta, a partir do seu papel, em ordem, antes que a carteira abra. Nenhum endereço aparece até que elas coincidam. Uma palavra errada ou uma 25ª palavra errada não assina nada.

O app avisa, na tela de palavras de uma carteira nova e na tela Backup da carteira, que limpar os dados dele ou desinstalá-lo apaga todas as carteiras: veja [Notas de segurança](#safety).

Próximo: [Receber](#receive).

## Receber {#receive}

### Início {#home}

O Início mostra o saldo comprovado, o valor que foi informado mas ainda não comprovado, e o seu endereço de recebimento como código QR. O selo abaixo do código permite comparar o endereço com o que está no papel. Pressione e segure para escanear. Os termos são explicados em [Saldo e Histórico](#history). Depois de desbloquear, o app abre em Início.

### Solicitar um valor {#request}

Solicitar um valor coloca um valor dentro do código QR para que quem paga não precise digitá-lo; ou, com Receber qualquer valor marcado, mostra um código de endereço simples, sem valor. Quando nada é solicitado, quem paga escolhe o valor.

### Mostrar a quem paga {#show-payer}

Depois de solicitar um valor, abre-se uma tela cheia que você vira para quem paga: só o valor e o código QR, em uma moldura verde com uma ondulação suave. Seu saldo, o nome da carteira, os selos e a rota não aparecem. Toque duas vezes para fechar. Para uma solicitação sem valor, mostra um código de endereço simples na moldura verde, e nada que identifique você.

### O cartão de recebimento {#receive-card}

O cartão de recebimento impresso mostra o endereço completo para entregar a quem paga, de modo que o selo do endereço possa ser recriado a partir do papel. O Print ID e o selo da página dele nunca carregam o selo da carteira. Veja [Backups](#backups).

### Enquanto uma varredura está pendente {#home-sweep}

Enquanto uma varredura ainda não está confirmada, o Início não mostra nenhum endereço de recebimento, para que ninguém que pague você possa ser ligado às moedas que você moveu. Veja [Varredura de uma chave de papel](#sweep).

### Depois de uma restauração {#home-gap}

Quando uma restauração pode deixar moedas de fora por causa de uma sequência de endereços não usados, o Início diz quantos endereços ainda restam até esse ponto. Veja [Restaurar e importar](#restore).

Próximo: [Enviar](#send).

## Enviar {#send}

Enviar lê links e códigos QR `bitcoin:` (BIP 21): eles abrem Enviar com o endereço e o valor já preenchidos. Os pagamentos podem ir para handles PayMail (somente envio). As moedas que serão gastas são escolhidas do mesmo modo em todos os dispositivos (BRC-221, veja [Padrões BRC usados](#brc)). Saídas de 1 satoshi nunca são gastas.

### Confira este pagamento {#check-payment}

Antes de qualquer assinatura, a revisão mostra quem recebe, a taxa, para onde vai o troco e o total que sai da carteira. Antes de cada pagamento sair, a transação assinada é comparada com o que você revisou, byte a byte (saídas, valores, chave do troco, taxa, moedas), e conferida de novo quanto a scripts, assinaturas e limites de taxa. Confira cada endereço e cada valor antes de enviar: os pagamentos não podem ser revertidos ([Notas de segurança](#safety)).

### Moedas e taxas {#fees}

Antes de cada gasto, um segundo operador independente é consultado sobre cada moeda; se ele disser que foi gasta ou não a conhecer, nada é assinado (a menos que você defina o mínimo de fontes independentes como 1; nesse caso, uma moeda sobre a qual nenhuma segunda fonte possa responder precisa da sua marcação para aquele pagamento). O mínimo de fontes independentes é definido em Rede ([Rede e privacidade](#privacy)). Apenas moedas comprovadas são gastas; valores informados nunca são gastos ([Saldo e Histórico](#history)). O motivo de consultar um segundo operador, e o que ele fica sabendo, está em [O que o celular verifica e no que ele confia](#verifies).

### Enviar para minhas carteiras {#send-own}

Enviar pode escolher outra carteira deste app em uma lista, de modo que o endereço nunca passe pela área de transferência. A revisão mostra o nome da carteira e o seu selo.

### Enviar a partir do papel {#send-paper}

Uma carteira de nível 2 não pode gastar sozinha: você digita suas palavras, com todos os rádios desligados, para um pagamento. O celular deriva a chave da conta a partir do que você digitou e a compara com a da carteira. Os gastos do nível 3 são assinados no seu dispositivo offline e vão e voltam por código QR animado; cada assinatura é conferida com a chave que o próprio celular deriva, sobre a transação que o celular montou (o nível 3 está desligado nesta versão, veja [Os três níveis de frio](#levels)).

### PayMail {#paymail}

O envio por PayMail pergunta ao host para onde enviar. O PayMail passa pelo Tor, em um circuito próprio. Sem o Tor, o app pergunta antes, uma vez por pagamento, e diz claramente que o host e a sua rede verão um ao outro. O que um host PayMail fica sabendo está em [Rede e privacidade](#privacy), e os padrões usados estão em [Padrões BRC usados](#brc). Receber por PayMail não é suportado: o SimplySats não tem handle.

Próximo: [Saldo e Histórico](#history).

## Saldo e Histórico {#history}

### Comprovada e Informada {#proven}

Um pagamento só conta como **Comprovada** quando os bytes dele resultam no id da transação por hash e a prova de Merkle dele leva à raiz de Merkle de um cabeçalho que o celular possui. Qualquer outro caso é **Informada**, mostrada menor e nunca gasta. Veja [O que o celular verifica e no que ele confia](#verifies).

### Histórico {#history-list}

O Histórico lista cada pagamento com a data e o valor, marcado como Comprovada ou Informada. Os pagamentos feitos por uma varredura ou uma importação levam uma nota própria, como De chave de papel ou Da importação de uma carteira, parte 3 de 50. Uma nota que você escreve nunca é substituída. Veja [Varredura de uma chave de papel](#sweep).

### Início offline {#offline-start}

O último saldo comprovado aparece com a sua idade em todo início, porque cada abertura é offline ([Rede e privacidade](#privacy)). O endereço de recebimento e o QR continuam funcionando.

Próximo: [Backups](#backups).

## Backups {#backups}

**As palavras são o backup.** As palavras BIP 39 (e a 25ª palavra, se você escolheu uma) restauram todas as moedas. Nenhum recurso pode
criar um estado que as palavras não consigam recuperar: não há rótulos, contatos, notas, handles nem contas extras de que uma moeda possa
depender. Abaixo das palavras você escreve uma linha, a **linha do caminho**:

```
BIP39  m/44'/0'/0'  P2PKH  gap 20  BSV
```

Com as palavras e essa linha, qualquer ferramenta BIP 39 que aceite um caminho personalizado encontra as suas moedas. Observação: muitas carteiras
Bitcoin (BTC) também abrem `m/44'/0'` por padrão. As moedas desta carteira são BSV. Para usar as palavras, veja [Restaurar e importar](#restore).

Cópias extras, todas opcionais:

### A folha de backup em papel {#paper}

Impressa pelo app (Imprimir folha de backup). Ela traz tudo, menos as palavras: caixas numeradas vazias para
escrevê-las à mão, o selo e o código da carteira, o caminho, a quantidade de palavras, se uma 25ª palavra é usada (nunca a
palavra em si) e um cartão somente observação com o QR da xpub. O cartão somente observação permite que um celular observe a carteira e compare o selo dela; ele não pode gastar. Abaixo de cada selo, uma pequena etiqueta diz o tipo dele e o que ele cobre, e no rodapé há um Print ID, o número da página e um selo de página. Um cartão de recebimento com um QR de endereço pode ser acrescentado ([Receber](#receive-card)). **Salvar como PDF**
grava a mesma folha como arquivo (cada gravação recebe um novo Print ID e novos selos de página), sem palavras e sem chave privada. Imprimir as próprias palavras é uma opção que exige uma
confirmação digitada. O app nunca salva uma página que mostre as suas palavras como um arquivo PDF comum que qualquer pessoa possa abrir; essa
página só é guardada dentro do arquivo de backup criptografado. Todo PDF que o app salva não traz metadados: nem data, nem
dispositivo, nem nome ou qualquer outra informação de identificação. Os selos da página são explicados em [O Inkan Checker](#inkan).

### O arquivo de backup criptografado {#backup-file}

Mais > Arquivo de backup grava as suas carteiras em um só arquivo no formato aberto age, trancado
com uma senha de backup separada (12 ou mais caracteres, ou uma frase de 6 palavras que o app gera). O app grava o arquivo, lê
de volta e confere cada carteira antes de dizer que terminou. O arquivo também leva a folha de backup de cada carteira como PDF.
**Salvar também a ferramenta de descriptografia** (marcada por padrão) grava uma pasta `simplysats-decrypt`, pelo seletor de pastas, com
a ferramenta age para Windows, Linux e macOS, a licença dela, um breve passo a passo e os hashes, e confere cada arquivo gravado.

**Testar arquivo de backup** abre um arquivo e mostra cada carteira com o seu selo, sem alterar nada. A configuração oferece
**Restaurar a partir de arquivo de backup** ([Restaurar e importar](#restore)).

A 25ª palavra nunca está em nenhum arquivo nem em nenhuma folha impressa.

### Abra o seu arquivo de backup sem o SimplySats {#open-file}

O arquivo de backup é um arquivo age padrão, então você nunca precisa do SimplySats para lê-lo. Use a ferramenta incluída (na pasta
`simplysats-decrypt`, se você manteve a opção marcada na exportação; os mesmos arquivos estão no repositório em `app/src/main/assets/decrypt/`) ou qualquer ferramenta age
v1:

```
age -d -o backup.json simplysats-backup-2026-12-01.age
```

Digite a senha do backup. Ela é usada na forma Unicode NFC, que a maioria dos teclados já produz. Uma frase de 6 palavras gerada pelo app
é digitada em minúsculas, com um espaço entre as palavras, exatamente como mostrada. Em `backup.json`, `words`
são as suas palavras BIP 39, `has_passphrase` diz se uma 25ª palavra também é necessária (ela nunca está no arquivo), `path` é
`m/44'/0'/0'`, e os registros somente observação trazem uma `xpub` em vez de palavras. As carteiras de nível 2 e de nível 3 nunca guardam as palavras no celular,
então o arquivo de backup traz apenas a chave pública delas, nunca as palavras. Uma carteira de nível 2 volta como nível 2: você gasta
digitando as palavras do seu papel, como antes. Uma carteira de nível 3 volta somente observação: você vê os endereços e o saldo dela,
e para gastar você pareia o seu assinador offline de novo, porque o pareamento não é guardado no backup. Suas moedas também não
são movidas em nenhum dos casos.

**Aviso: o `backup.json` descriptografado contém as suas palavras. Quem o ler pode gastar as suas moedas. Apague-o quando
terminar e nunca o deixe em uma pasta na nuvem.**

As instruções por sistema (Windows, Linux, macOS, incluindo a nota de primeira abertura no macOS) estão no guia de backups do repositório ([Mais documentação](#docs)). O formato do arquivo de backup também está no repositório.

### As folhas PDF dentro do arquivo {#pdf-inside}

Todo arquivo de backup também leva a folha padrão de cada carteira como PDF (sem palavras, para que você possa imprimi-la de novo a partir de um computador), na
lista opcional `attachments` do `backup.json`. Para gravar os PDFs como arquivos, a partir da pasta que contém o `backup.json`:

```
jq -r '.attachments[] | [.name, .data] | @tsv' backup.json | while IFS=$'\t' read -r n d; do printf %s "$d" | base64 -d > "$n"; done
```

Qualquer visualizador de JSON também serve: cada entrada tem um `name` e o seu `data` em Base64. Se você marcou "Incluir uma folha de palavras imprimível" ao
criar o arquivo, um PDF `kind: "words"` também está lá. **Esse PDF é tão secreto quanto as palavras: ele as mostra, junto com a chave
privada. Apague-o quando terminar.**

### Se os dados forem apagados {#cleared}

**Limpar os dados do app, ou desinstalá-lo, apaga do celular todas as carteiras e o desbloqueio (o PIN ou a senha).** No Android isso é Configurações > Apps > SimplySats > Armazenamento > Limpar dados (ou Limpar armazenamento), ou Desinstalar. Só as
palavras, ou um arquivo de backup, trazem uma carteira de volta (para uma carteira de nível 2, o arquivo não contém palavras: só o papel pode gastar; uma 25ª palavra nunca está no arquivo). O backup em nuvem do próprio Android e a transferência de celular para celular não levam nenhum dado do app, de propósito (todos os domínios são
excluídos no manifesto), então um celular novo começa vazio e é restaurado a partir das palavras ou de um arquivo de backup. Veja [Restaurar e importar](#restore).

Próximo: [Restaurar e importar](#restore).

## Restaurar e importar {#restore}

### Restaurar a partir das palavras {#restore-words}

Digite as palavras de uma carteira que você já tem e escolha o nível e o número de palavras dela. Com as palavras e a linha do caminho, qualquer ferramenta BIP 39 que aceite um caminho personalizado pode abrir as suas moedas: as suas palavras, o caminho `m/44'/0'/0'`, endereços P2PKH comuns, uma busca antecipada de 20 endereços não usados. O SimplySats não procura em outros caminhos. As palavras são conferidas com a chave da carteira ([O que o celular verifica e no que ele confia](#verifies)).

### Restaurar a partir de um arquivo de backup {#restore-file}

A configuração oferece Restaurar a partir de arquivo de backup. Veja [Backups](#backups) para saber como o arquivo é criado e aberto, e como cada nível volta.

**Restaurar um arquivo apenas adiciona carteiras.** Nunca substitui nem apaga uma carteira que já está no celular. Uma carteira do arquivo que já está aqui é ignorada e mantém o seu nome e o seu nível. Uma carteira diferente é adicionada às que você tem, até 100 carteiras em um celular.

A agenda de endereços e as notas do arquivo são somadas às que você tem; se ambas têm a mesma entrada, a sua permanece. Uma moeda congelada no arquivo também é congelada no celular, mesmo que você a tenha descongelado depois de criar esse arquivo. Você pode descongelá-la de novo. Um arquivo mais antigo não contém as carteiras que você adicionou depois; por isso, crie um novo arquivo de backup depois de adicionar uma.

Um arquivo cujas carteiras já estão todas no celular ainda assim traz de volta as moedas congeladas, as notas e a agenda de endereços: não marque nada e toque em Restaurar. Isso também funciona quando o celular tem 100 carteiras.

### Observar uma carteira {#watch}

O SimplySats pode observar qualquer xpub de conta. Uma carteira somente observação recebe e mostra o saldo e não pode gastar. A folha de papel traz um QR da xpub que outras ferramentas de observação podem ler ([Backups](#paper)).

### Segurança na restauração {#restore-gap}

Uma restauração nunca avança mais de 20 endereços não usados além do último pagamento comprovado. Quando uma restauração pode deixar moedas de fora por causa de uma sequência de endereços não usados, o Início diz quantos endereços ainda restam até esse ponto. Uma restauração a partir das palavras e uma a partir de um arquivo de backup consultam dois operadores sobre cada endereço e apontam qualquer operador que tenha deixado de fora o que outro informou; uma xpub somente observação não faz isso. Uma restauração é o momento menos privado: veja [Rede e privacidade](#privacy).

### Importar de outra carteira {#import-cash}

As suas palavras do SimplyCash não abrem como uma carteira SimplySats, porque o caminho é diferente. **Importar de outra carteira**
move as moedas: ele deriva as chaves antigas tanto pela derivação padrão quanto pela anterior à 0.0.80, escaneia pelo Tor,
mostra o que encontrou e varre o BSV para a sua carteira SimplySats, por padrão como uma transação por endereço antigo, cada uma para o seu próprio endereço de recebimento não usado, de modo que os endereços antigos nunca sejam ligados na cadeia (ou em um só pagamento, se você preferir). A importação é em um só sentido. Os pagamentos feitos por uma importação levam uma nota como Da importação de uma carteira, parte 3 de 50 ([Saldo e Histórico](#history)). As diferenças entre as duas carteiras estão em [Diferenças em relação ao SimplyCash](#simplycash).

### Sementes Electrum {#electrum}

Sementes do Electrum e do ElectrumSV como carteira restaurada: detectadas e explicadas, não abertas (a importação de outra carteira varre as moedas delas para cá). Outros tipos de endereço ou caminhos, por exemplo BIP 84, também não funcionam.

Próximo: [Varredura de uma chave de papel](#sweep).

## Varredura de uma chave de papel {#sweep}

A varredura move as moedas de uma chave de papel antiga para esta carteira. Uma varredura lê chaves WIF (comprimidas ou não) e chaves BIP 38 (dos dois tipos), de qualquer carteira, somente moedas comprovadas. Ela mostra o que foi encontrado, o que está listado mas não foi varrido e a taxa, e deixa você escolher Manter separadas ou Um só pagamento. Ela avisa quando a chave de papel foi digitada em um celular online.

Com Manter separadas escolhido, cada endereço antigo é varrido em uma transação própria. A revisão lista a taxa das duas opções e depois cada transação com o seu valor, a sua taxa e o endereço novo e o selo que ela paga. Nada na cadeia liga os endereços antigos entre si.

Quando só algumas transações de uma varredura saíram, o app diz quantas, e por que cada uma das outras não saiu. Enviar de novo só é oferecido onde pode ajudar. O papel ou as palavras continuam seguros até que todas as transações estejam concluídas.

Enquanto uma varredura ainda não está confirmada, o Início não mostra nenhum endereço de recebimento ([Receber](#home-sweep)). Os pagamentos levam uma nota automática no Histórico, como De chave de papel ([Saldo e Histórico](#history)). As varreduras usam circuitos próprios ([Rede e privacidade](#privacy)).

Próximo: [Rede e privacidade](#privacy).

## Rede e privacidade {#privacy}

### Como o celular se conecta {#connects}

- **Offline em todo início.** Cada abertura é offline: sem Tor, sem nenhuma rede. O último saldo comprovado aparece com a sua
  idade, e o endereço de recebimento e o QR continuam funcionando. Qualquer coisa que precise da rede pergunta "Ficar online?" antes. O modo online dura
  até você fechar o app.
- **Tor por padrão.** O Tor (Arti, o cliente em Rust do Tor Project) é embutido no app. "Conectar sem Tor" existe
  para quando você precisar: desligado em todo início, nunca salvo, atrás de um aviso claro, com um banner em todas as telas enquanto estiver ligado.
- **A xpub nunca sai do celular.** As consultas vão um endereço por vez, como hashes de script do ElectrumX, nunca como uma única chamada
  "aqui está a minha carteira".
- **Distribuição.** Cada endereço é atribuído a um operador por um hash com chave, de modo que, no uso rotineiro, nenhum operador isolado veja
  a carteira inteira. A parte de cada operador é dividida em pequenos lotes, cada um em seu próprio circuito do Tor. Transmissões, downloads de
  cabeçalhos, varreduras e PayMail usam circuitos próprios.
- **Explorador de blocos: desativado, e só o Tor Browser.** Em um pagamento você sempre pode **Copiar ID completo**: o ID completo da transação vai para a área de transferência, marcado como privado, e sai dela depois de cerca de dois minutos. **Abrir no explorador** fica desativado até você definir o seu próprio explorador no menu (**Explorador de blocos**: um endereço como `https://whatsonchain.com/tx/` (o app acrescenta o ID da transação), `https://`, ou `http://` para um endereço `.onion`). Então ele entrega a página ao Tor Browser, e a nenhum outro navegador, porque o Tor do próprio app não pode carregar a página de outro app. Se o Tor Browser não estiver instalado, nada abre e o endereço é mostrado para copiar. O explorador fica sabendo qual transação você consultou e que ela lhe interessa; ele pode ligar várias consultas em uma mesma sessão do Tor Browser (use Nova identidade entre as consultas), e uma consulta logo depois de um pagamento sugere que você o enviou ou recebeu. Antes de entregar o link, o app confere se o Tor Browser instalado está assinado com o certificado do Tor Project (fixado no app). Se isso não puder ser confirmado, nada abre e o endereço é mostrado para copiar. Nada contata um explorador a menos que você o tenha ativado e tocado.
- **Sem registros que importem.** Os registros não contêm chave, palavra, endereço nem valor. Um id de transação é cortado em 8 caracteres, e os textos de erro são mantidos como o sistema os fornece.

Você escolhe quantas fontes independentes devem conferir as suas moedas na tela Rede. Os servidores ElectrumX públicos são consultados com o protocolo 1.4, pelo Tor.

### O que cada parte fica sabendo {#learns}

- **Um operador de consulta, uso rotineiro.** Fica sabendo: os endereços atribuídos a ele (com os dois operadores embutidos, cerca de metade), em lotes fixos de até 4 por rodada de uma passagem, e quando foram consultados. Não fica sabendo: o seu endereço IP, a xpub. Como o SimplySats fecha a brecha: Toda requisição passa pelo Tor, então o operador vê um endereço de saída, não o seu. Os endereços são consultados um de cada vez como hashes de script, nunca como uma carteira. Um hash com chave os divide entre os operadores, e cada lote usa o seu próprio circuito, com pausas entre os lotes. O horário ainda pode sugerir que lotes pertencem juntos; as pausas reduzem isso e não o eliminam. Uma transação é buscada uma só vez, no primeiro grupo que a listou, então um operador pode ver que dois dos seus grupos pertencem a uma só carteira. Se um operador não consegue fornecer uma transação, o outro operador é consultado por ela e fica sabendo o id dela.
- **O mesmo, durante uma restauração a partir das palavras ou de um arquivo de backup.** Fica sabendo: todos os endereços da carteira (a restauração a partir das palavras e a partir de um arquivo de backup consultam dois operadores sobre cada endereço; uma xpub somente observação não faz isso). Não fica sabendo: o seu endereço IP, a xpub. Como o SimplySats fecha a brecha: Os mesmos circuitos do Tor e os mesmos lotes. Consultar dois operadores é deliberado: um operador mentiroso não consegue esconder moedas. O custo é que cada um dos dois vê os endereços, então uma restauração é o momento menos privado. As palavras ficam no celular.
- **O segundo operador, antes de um gasto.** Fica sabendo: os endereços das moedas que estão prestes a ser gastas. Não fica sabendo: o seu endereço IP, a xpub. Como o SimplySats fecha a brecha: Só as moedas que serão gastas são consultadas, em um circuito próprio. Essa verificação é o que impede que um único operador lhe passe uma moeda falsa.
- **Uma fonte de cabeçalhos.** Fica sabendo: que alguém baixa cabeçalhos. Não fica sabendo: os seus endereços. Como o SimplySats fecha a brecha: Os cabeçalhos são dados públicos e não carregam endereço. A requisição roda em um circuito do Tor próprio, e os cabeçalhos só são aceitos pela regra do maior trabalho, de modo que uma fonte não consegue passar cabeçalhos sem prova de trabalho real. Um bloco de trabalho real da primeira fonte basta para estender a cadeia, então vale esperar vários blocos por um pagamento grande.
- **Os servidores de transmissão.** Ficam sabendo: uma transação. Não ficam sabendo: o seu endereço IP. Como o SimplySats fecha a brecha: A transmissão usa um circuito novo do Tor, separado das consultas, então um servidor não consegue ligar a transação às consultas pelo circuito. Os servidores de transmissão são os operadores de consulta, então um operador que também respondeu às suas consultas vê quais dos seus endereços estão na transação e pode adivinhar pelo horário. A transação em si é pública por natureza.
- **Um host PayMail.** Fica sabendo: o valor, o pagamento, o nome do seu próprio usuário. Não fica sabendo: o seu endereço IP, os seus outros endereços. Como o SimplySats fecha a brecha: O PayMail passa pelo Tor, em um circuito próprio. Sem o Tor, o app pergunta antes, uma vez por pagamento, e diz claramente que o host e a sua rede verão um ao outro.
- **A sua ponte de retransmissão, se você adicionar uma.** Fica sabendo: as transações que você envia. Não fica sabendo: os seus endereços. Como o SimplySats fecha a brecha: Desligada, a menos que você a adicione. Ela passa pelo Tor como qualquer outro servidor. A sua própria ponte é a única forma de um servidor de sua escolha ver os seus envios.
- **A rede do seu celular ou o Wi-Fi.** Fica sabendo: que o celular usa o Tor. Não fica sabendo: mais nada. Como o SimplySats fecha a brecha: O Tor esconde quais servidores e o que é perguntado. "Conectar sem Tor" fica desligado em todo início, nunca é salvo e mostra um banner em todas as telas enquanto estiver ligado.
- **Nós.** Ficamos sabendo: nada. Não existe servidor nosso. Como o SimplySats fecha a brecha: Não há conta, nem análises de uso, nem verificação de atualização. O botão Sobre só entrega o link das versões ao seu navegador, depois de perguntar; o app em si não envia nada. Os registros não contêm chave, palavra, endereço nem valor.

Os detalhes de consultas, distribuição e circuitos estão na referência do repositório ([Mais documentação](#docs)). O que o celular confere por conta própria: [O que o celular verifica e no que ele confia](#verifies).

Próximo: [O que o celular verifica e no que ele confia](#verifies).

## O que o celular verifica e no que ele confia {#verifies}

### Verificado no celular {#verified}

- **Cabeçalhos de bloco.** O app traz um ponto de verificação e uma escada de hashes desde o bloco gênese, e confere cada novo
  cabeçalho quanto à prova de trabalho, ao encadeamento, à regra de dificuldade e às regras de tempo. A cadeia com mais trabalho vence. Um
  servidor pode oferecer cabeçalhos, e todo cabeçalho precisa trazer prova de trabalho real, mas um cabeçalho de uma só fonte é aceito na hora: o celular não espera uma segunda fonte nem blocos por cima. Para um valor grande, espere vários blocos a mais antes de confiar nele.
- **Cada depósito.** Um pagamento só conta como **Comprovada** quando os bytes dele resultam no id da transação por hash e a prova de Merkle dele
  leva à raiz de Merkle de um cabeçalho que o celular possui. Qualquer outro caso é **Informada**, mostrada menor e nunca gasta. ([Saldo e Histórico](#history))
- **Cada pagamento que você faz**, antes de sair: a transação assinada é comparada com o que você revisou, byte a
  byte (saídas, valores, chave do troco, taxa, moedas), e conferida de novo quanto a scripts, assinaturas e limites de taxa. ([Enviar](#check-payment))
- **Assinaturas do nível 3** (o nível 3 está desligado nesta versão). Cada assinatura do assinador offline é conferida com a chave que o próprio celular deriva,
  sobre a transação que o celular montou.
- **As palavras que você digita.** Na verificação de backup, na restauração e em cada gasto a partir do papel, o celular deriva a chave da conta
  a partir do que você digitou e a compara com a da carteira. Uma palavra errada ou uma 25ª palavra errada não assina nada. ([Comprove o backup](#prove))

### Confiança, e como ela é limitada {#trusted}

- **Que uma moeda ainda não foi gasta.** Ninguém pode provar isso. Antes de cada gasto, um segundo operador independente é consultado
  sobre cada moeda; se ele disser que foi gasta ou não a conhecer, nada é assinado (a menos que você defina o mínimo de fontes independentes como 1; nesse caso, uma moeda sobre a qual nenhuma segunda fonte possa responder precisa da sua marcação para aquele pagamento).
- **Que nenhum depósito foi escondido.** Um servidor pode deixar um pagamento de fora. Uma restauração a partir das palavras e uma a partir de um arquivo de backup consultam
  dois operadores sobre cada endereço e apontam qualquer operador que tenha deixado de fora o que outro informou; uma xpub somente observação não faz isso.
- **A discrição dos servidores.** Um servidor fica sabendo sobre quais endereços é consultado. Veja [Rede e privacidade](#learns).

A lista completa do que o app defende e do que ele não consegue está no
modelo de segurança do guia do repositório ([Mais documentação](#docs)).

### Outro app cobrindo a tela {#overlay}

Alguns apps podem desenhar sobre outros apps, e um app hostil poderia tentar fazer você tocar em algo diferente do que vê. O SimplySats ignora todo toque que chega enquanto outra janela o cobre, e avisa: "Outro app está desenhando sobre o SimplySats. Feche-o para continuar." No Android 12 e posteriores ele também pede ao telefone que oculte as janelas de sobreposição de outros apps enquanto o SimplySats está aberto (a permissão normal HIDE_OVERLAY_WINDOWS, sem pedido), então escurecedores de tela, filtros de luz azul e balões de conversa somem enquanto você o usa e voltam quando você sai. Serviços de acessibilidade não são sobreposições e não são afetados. No Android 7 a 11, onde as sobreposições não podem ser ocultadas, um app escurecedor de tela ou filtro de luz azul faz o SimplySats ignorar os toques até que esse app seja desligado.

### Ler, copiar e a retenção de recebimento {#scanning}

- **Luz.** As telas de leitura em um telefone com flash têm um botão de luz para ler um código no escuro. Ela se apaga quando você sai da tela, quando o app vai para segundo plano e quando ele se bloqueia.
- **Velocidade.** O tamanho da câmera segue o maior código que uma tela pode receber. As leituras animadas e as da tela inicial começam pequenas e sobem um degrau se nada for lido, e é pedida uma taxa constante de 30 quadros por segundo. Um quadro que não é lido é tentado de novo girado 90 graus, e todo código que o app mostra é antes conferido com o leitor próprio do scanner e desenhado de novo se não pudesse ser lido.
- **Economia de bateria.** A economia de bateria deixa a câmera mais lenta: desligue-a enquanto lê um código em movimento. Quando está ligada, as telas de leitura e de código mostram uma dica de uma linha com um botão que abre os ajustes de economia de bateria do telefone.
- **Selos.** Um selo de endereço é desenhado com pelo menos 48 dp de altura ao lado de um endereço e 96 dp de altura na revisão de um envio ou de uma varredura, para poder ser comparado com o papel.
- **Área de transferência.** Tudo o que o app copia (um endereço, um xpub, um ID de transação, um link) é marcado como privado e sai da área de transferência depois de cerca de dois minutos.
- **Retenção de recebimento.** Enquanto a verificação de uma restauração ou importação não termina (em andamento, cancelada, falha ou adiada), nenhum endereço de recebimento é mostrado: nem em Início, nem na lista de recebimento, nem em uma folha de backup ou de impressão, nem como destino de uma varredura ou de uma carteira própria. **Verificar de novo** em Início inicia a verificação outra vez.

## O Inkan Checker {#inkan}

O Inkan Checker é um verificador de selos ao vivo para selos do padrão aberto de selos Inkan (BRC-145): qualquer tipo, e os selos de página de páginas de papel. Digite um tipo e alguns dados, ou um Print ID e um número de página, e veja o selo e o código enquanto digita, para comparar com um selo em papel ou em outra tela.

O app desenha os selos da carteira, do endereço e da versão com o padrão Inkan, e qualquer verificador Inkan pode conferir os selos que o SimplySats desenha. O verificador deste app e o verificador web do Inkan fazem o mesmo trabalho. Um app Inkan Checker independente, para conferir selos sem uma carteira, está previsto para o repositório do Inkan em <https://github.com/RexStarBSV/Inkan>. Ainda não está disponível.

O selo da versão deste app é comparado em [Instalar, verificar e atualizar](#install). Selos impressos: [Backups](#paper).

## Notas de segurança {#safety}

- **Limpar os dados do app, ou desinstalá-lo, apaga do celular todas as carteiras e o desbloqueio.** Só as suas palavras ou um arquivo de backup trazem uma carteira de volta. Veja [Se os dados forem apagados](#cleared).
- Ninguém deste projeto jamais vai pedir as suas palavras de recuperação, as suas chaves ou o seu PIN.
- Palavras perdidas não podem ser recuperadas por ninguém, e os pagamentos não podem ser revertidos. Confira cada endereço e cada valor antes de enviar, guarde bem o backup em papel e teste a sua restauração com um valor pequeno antes de confiar nela.
- No desbloqueio, cada tentativa errada com o seu PIN ou senha espera mais tempo do que a anterior.
- Um `backup.json` descriptografado e um PDF de palavras são tão secretos quanto as palavras: apague-os quando terminar ([Abra o seu arquivo de backup](#open-file)).
- Digite uma chave de papel somente em um celular em que você confia: a varredura avisa quando ela foi digitada em um celular online ([Varredura de uma chave de papel](#sweep)).
- O app avisa, e se recusa a criar carteiras, receber palavras ou chaves, ou gastar, quando percebe que roda dentro de um clonador ou de um app de espaço virtual (uma carteira existente ainda pode ser mostrada, copiada em backup e apagada); em outro espaço de usuário (um segundo usuário, um perfil de trabalho, a Pasta Segura) ele apenas avisa e não recusa nada.
- O que o app coleta está escrito no aviso de privacidade do repositório: nada.

Relacionado: [Sem garantia, e a sua responsabilidade](#warranty) e [Como relatar um problema de segurança](#security-report).

## Instalar, verificar e atualizar {#install}

O SimplySats é um app Android (Android 7.0 ou mais recente; o nível 1 exige Android 11 ou mais recente). Ele é publicado na página de versões do repositório (https://github.com/RexStarBSV/SimplySats/releases) como
`simplysats-universal.apk` (celulares: um só arquivo para arm64-v8a e armeabi-v7a) e `simplysats-emulator-x86_64.apk`
(**somente para emuladores, não para celulares**). A página lista o SHA-256 de cada APK e traz o seu **selo da versão** do padrão aberto de selos Inkan (BRC-145).

### Antes de instalar {#before-install}

Antes de instalar, em um computador:

1. Baixe o `simplysats-universal.apk`. Use o arquivo x86_64 somente dentro de um emulador.
2. Calcule o SHA-256 dele e compare com a página da versão:
   - Linux: `sha256sum <file>.apk`
   - macOS: `shasum -a 256 <file>.apk`
   - Windows: `certutil -hashfile <file>.apk SHA256`
3. Compare o código `ik1` completo do selo da versão (`ik1` e mais 64 dígitos hexadecimais). A versão traz um arquivo auxiliar (`<apk>.inkan.json`)
   e a imagem do selo (`<apk>.inkan.png`). O selo é calculado a partir do SHA-256 do APK. A imagem e o
   `short_code` mais curto do arquivo auxiliar são etiquetas para reconhecer um arquivo, nunca uma verificação: eles guardam poucos bits, e alguém que consiga
   forçar um arquivo alterado poderia criar um que coincida. O SHA-256 (passo 2) e o código completo são a verificação de verdade. Um
   verificador Inkan recalcula o selo a partir do arquivo baixado: o [verificador web](https://rexstarbsv.github.io/Inkan/web/inkan-verify.html)
   roda em um navegador e não precisa de conta (veja [O Inkan Checker](#inkan)).
4. Confira o certificado de assinatura: execute `apksigner verify --print-certs simplysats-universal.apk` (o `apksigner` está na pasta build-tools do
   SDK do Android, que normalmente não está no PATH). A linha `Signer #1 certificate SHA-256 digest` deve ser igual à
   linha de `releases/signing-certificate.sha256.txt` neste repositório, na tag da versão. Esse arquivo é o único valor
   que é mantido separado da página da versão e não muda de uma versão para outra, então quem consiga substituir os
   arquivos da página da versão não consegue alterá-lo também. Se o arquivo ainda não contém nenhum valor, nenhuma versão foi assinada com a chave.

Ninguém deste projeto jamais vai pedir as suas palavras de recuperação, as suas chaves ou o seu PIN.

Um único bloqueio do app (PIN ou senha) vale para todas as carteiras do telefone. A 25ª palavra opcional de uma carteira e a senha de cada arquivo de backup são segredos separados, cada um por si.

O bloqueio: uma regra para todas as carteiras, inclusive as só de observação: um PIN de 10 ou mais dígitos ou uma senha de 8 ou mais caracteres. Um bloqueio mais curto de uma versão antiga ainda abre o app, e então o app pede um novo antes de continuar (os dados da carteira não são tocados). PIN ou senha errados: as 4 primeiras tentativas são livres, depois a espera dobra de 1 segundo até 5 minutos. Nada é apagado, nunca. A tabela completa está no modelo de segurança do guia do repositório ([Mais documentação](#docs)).

O app também se bloqueia sozinho quando fica na frente, desbloqueado, por 5 minutos sem um toque nem uma tecla. Menu > Bloqueio automático define 1, 2, 5, 10 ou 15 minutos; não existe "nunca". Um código QR em movimento ou uma leitura em andamento não conta como uso, e um pagamento sendo enviado ou um arquivo de backup sendo gravado termina antes do bloqueio, por no máximo mais 5 minutos.

### Depois de instalar {#after-install}

Depois de instalar, Mais > Sobre e licenças mostra o nome do pacote (que deve ser
`io.github.rexstarbsv.simplysats`; as Informações do app do Android não o mostram), o nome e o código da versão, o
SHA-256 do arquivo do app instalado, o código e o selo dele, o SHA-256 do certificado de assinatura e o commit do código-fonte. Um app
adulterado, ou uma cópia dele, pode mentir sobre si mesmo, então a verificação forte é a feita no computador, antes de instalar. O app
também avisa, e se recusa a criar carteiras, receber palavras ou chaves, ou gastar, quando percebe que roda dentro de um clonador ou de um
app de espaço virtual (uma carteira existente ainda pode ser mostrada, copiada em backup e apagada); em outro espaço de usuário (um segundo usuário, um
perfil de trabalho, a Pasta Segura) ele apenas avisa e não recusa nada. Um imitador com outro nome de pacote não pode ser visto
por dentro (o app não pede a permissão para listar outros apps), então só as verificações acima o pegam.

Permissões: `INTERNET` (só usada depois que você fica online), `CAMERA` (escanear códigos QR), `ACCESS_NETWORK_STATE` (uma permissão normal:
ela permite que o app pergunte ao celular se há alguma rede conectada, para distinguir "sem rede" de "o Tor está bloqueado"; ela não lê nada mais
e não envia nada), as permissões biométricas da biblioteca de impressão digital e `io.github.rexstarbsv.simplysats.DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION` (uma permissão de assinatura da biblioteca androidx.core que protege os receptores do próprio app). Também usa a permissão normal `HIDE_OVERLAY_WINDOWS` (sem aviso): a partir do Android 12, pede ao celular que oculte as janelas sobrepostas de outros apps enquanto o SimplySats está aberto. O app também procura apenas os dois nomes de pacote do Tor Browser (uma consulta de pacotes, não uma permissão) para saber se o Tor Browser está instalado; não consegue ver nenhum outro app. A versão de lançamento falha se houver qualquer outra permissão.

### Atualizar {#updating}

Já usa uma versão anterior? Instale o novo APK POR CIMA do app antigo e toque em Atualizar. NÃO desinstale antes, e NÃO limpe os dados dele: qualquer uma das duas ações apaga todas as carteiras do celular, e só as suas palavras de recuperação as trazem de volta ([Notas de segurança](#safety)). Quando chegar uma nova beta, encontre-a em Mais > Sobre e licenças, ou acompanhe as versões do repositório. A versão, o commit do código-fonte, o SHA-256 do certificado de assinatura e os códigos de selo (`ik1`) de uma versão estão na página de versão dela no GitHub
e, com a versão seguinte, em `releases/<version>/`. Uma árvore com tag não pode conter os próprios hashes.

A imagem do selo e o código curto são apenas etiquetas; o SHA-256 e o código completo são a verificação. Os registros de cada versão (arquivos de selo, `SHA256SUMS`, impressão digital do certificado) estão na pasta `releases/` do repositório.

### Builds {#builds}

O build é reproduzível: nenhum horário de compilação entra no APK, as dependências são fixadas, e dois builds limpos do mesmo commit dão o mesmo APK não assinado. A biblioteca do Tor é embutida no app, e um build sem uma biblioteca do Tor completa falha; ele nunca produz um app que rode sem o Tor. Os passos do build estão no repositório (https://github.com/RexStarBSV/SimplySats). `gold/` guarda vetores de teste congelados que todo build executa, e `gold/FORMAT-LEDGER.md` lista todos os formatos que o celular grava. Uma versão de formato nunca é redefinida; uma mudança é uma nova versão, e toda versão de lançamento ainda precisa abrir todas as antigas. As constantes de restauração (`m/44'/0'/0'`, cadeias 0 e 1, P2PKH, chaves comprimidas, versão de endereço `0x00`, limite de lacuna 20) nunca podem ser alteradas.

## Funciona com outras carteiras {#interop}

O que se sabe que funciona, cada item com o lugar onde é descrito. Nada aqui cita uma carteira específica como capaz de abrir palavras do SimplySats: isso só é afirmado depois de um teste na prática.

- **Qualquer ferramenta BIP 39 que aceite um caminho personalizado.** As suas palavras, o caminho `m/44'/0'/0'`, endereços P2PKH comuns, uma busca antecipada de 20 endereços não usados. O SimplySats não procura em outros caminhos. Veja [Restaurar e importar](#restore-words).
- **SimplyCash, em um só sentido.** As moedas dele passam para uma carteira SimplySats, com as duas derivações dele escaneadas. Veja [Importar de outra carteira](#import-cash).
- **Palavras do Electrum e do ElectrumSV, em um só sentido.** As palavras do tipo padrão (Electrum 2 e posteriores, ElectrumSV), com a extensão de semente se tiverem uma, e as palavras antigas do Electrum 1.x são lidas por Mais > Importar de outra carteira, e suas moedas são varridas para uma carteira SimplySats. Palavras do Electrum segwit e de dois fatores não são lidas. Uma frase que serve para dois tipos de carteira é procurada dos dois jeitos e você escolhe. Veja [Importar de outra carteira](#import-cash).
- **Outras carteiras BIP 39, em um só sentido.** As palavras delas em `m/44'/0'/0'`, `m/44'/236'/0'`, `m/44'/145'/0'` ou em um caminho que você digita, varridas do mesmo jeito.
- **Chaves de papel de qualquer carteira.** Uma varredura lê chaves WIF (comprimidas ou não) e chaves BIP 38 (dos dois tipos). Veja [Varredura de uma chave de papel](#sweep).
- **PayMail, somente envio.** Destinos de pagamento (BRC-28) e pagamentos BEEF (BRC-70), verificados em quatro hosts públicos em 2026-12-06, sem nenhum pagamento enviado (veja [Padrões BRC usados](#brc)). Receber por PayMail não é suportado. Veja [Enviar](#paymail).
- **Links e códigos QR `bitcoin:` (BIP 21).** Eles abrem Enviar com o endereço e o valor já preenchidos. Veja [Enviar](#send).
- **Um assinador offline.** Qualquer assinador offline que fale o formato de comunicação de assinador a frio, transportado por QR animado (BRC-225). O nível 3 está desligado nas versões de lançamento. Veja [Os três níveis de frio](#levels).
- **Somente observação.** A folha de papel traz um QR da xpub que outras ferramentas de observação podem ler, e o SimplySats pode observar qualquer xpub de conta. Veja [Backups](#paper) e [Observar uma carteira](#watch).
- **Servidores ElectrumX públicos.** Protocolo 1.4, pelo Tor. Veja [Rede e privacidade](#privacy).
- **Selos Inkan (BRC-145).** Qualquer verificador Inkan pode conferir os selos que o SimplySats desenha. Veja [O Inkan Checker](#inkan).

Sabidamente não funcionam:

- Sementes do Electrum e do ElectrumSV como carteira restaurada: detectadas e explicadas, não abertas (a importação de outra carteira varre as moedas delas para cá; veja [Sementes Electrum](#electrum)).
- Apps BRC-100.
- Outros tipos de endereço ou caminhos, por exemplo BIP 84.
- Receber por PayMail.
- BEEF atômico (BRC-95).

## Padrões BRC usados {#brc}

Um BRC é um Bitcoin Request for Comments: as especificações abertas do ecossistema BSV, mantidas no [repositório de BRCs](https://github.com/bsv-blockchain/BRCs). Os estados refletem o código desta versão.

No estado, AUTHORED significa que o autor desta carteira escreveu o padrão; IMPLEMENTED e PARTIAL dizem quanto dele o código cumpre.

- **BRC-10: Merkle proof standardised format.** Usa o formato da prova (índice, nós irmãos, alvo) para conferir um pagamento contra um cabeçalho de bloco; a prova é montada a partir do ramo de Merkle que um servidor Electrum envia, e o JSON BRC-10 de um indexador não é lido. Estado: PARTIAL: somente o formato da prova e a conferência. Onde: `core/.../Tsc.kt`.
- **BRC-28: Paymail Payment Destinations.** Pergunta a um host PayMail para onde enviar, no envio por PayMail; um host que só tem o destino básico é pago apenas para um endereço simples. Estado: PARTIAL: somente o lado do remetente; uma sonda ao vivo somente de leitura pelo Tor alcançou quatro hosts públicos (veja abaixo), sem nenhum pagamento enviado. Onde: `core/.../paymail/PayMail.kt`.
- **BRC-62: Background Evaluation Extended Format (BEEF) Transactions.** Monta o BEEF entregue a um host PayMail; o BEEF recebido não é lido pelo app (o leitor existe apenas para testes). Estado: PARTIAL: somente monta. Onde: `core/.../Beef.kt`, `paymail/PaymentBeef.kt`.
- **BRC-70: Paymail Receive BEEF.** Envia um pagamento a um host PayMail como BEEF. Estado: PARTIAL: somente o lado do remetente; uma sonda ao vivo somente de leitura pelo Tor alcançou quatro hosts públicos (veja abaixo), sem nenhum pagamento enviado. Onde: `core/.../paymail/PaymentBeef.kt`.
- **BRC-74: BSV Unified Merkle Path (BUMP) Format.** Monta as provas de Merkle dentro do BEEF e confere cada uma contra um cabeçalho que o celular possui antes do envio; o leitor existe apenas para testes. Estado: PARTIAL: monta e confere; o app não lê nenhuma. Onde: `core/.../Bump.kt`.
- **BRC-145: Registry-Free Typed Content Anchor with On-Chain Code Provenance.** Desenha os selos da carteira, do endereço e da versão (Inkan). Estado: AUTHORED; camada de âncora IMPLEMENTED, conferida com os vetores do padrão. Onde: `inkan/`, `core/.../data/InkanSeals.kt`.
- **BRC-221: Deterministic, Order-Independent Coin Selection for Privacy Wallets.** Escolhe quais moedas gastar, do mesmo modo em todos os dispositivos. Estado: AUTHORED; IMPLEMENTED, conferida com os vetores do padrão. Onde: `core/.../CoinSelection.kt`.
- **BRC-225: Animated-QR Air-Gap Transport for Arbitrary Payloads.** Leva um envio ao assinador offline e traz a assinatura de volta. Estado: AUTHORED; IMPLEMENTED (desenha quadros de 160 bytes, lê qualquer tamanho). Onde: `core/.../signer/AnimatedQr.kt`.

PayMail contra hosts reais: em 2026-12-06, uma sonda única, opcional, executou o cliente PayMail de produção pelo Tor contra os hosts públicos simply.cash, relayx.io, twetch.com e handcash.io, usando aliases inventados. Ela leu o documento de capacidades e o registro SRV de cada host e pediu um destino de pagamento. Três hosts (simply.cash, relayx.io, handcash.io) responderam com um "não encontrado" ou "requisição inválida" limpo para o alias desconhecido, e o cliente registrou cada um como uma recusa tipada; o twetch.com serviu uma página web em vez de um documento PayMail e a consulta terminou em uma recusa tipada. Toda requisição passou pelo Tor, sem nenhuma conexão direta. O que não foi testado ao vivo: qualquer requisição assinada, validação do remetente, consulta de chave pública, recebimento de uma transação ou BEEF, o caminho de sucesso para um alias existente, redirecionamentos (nenhum host redirecionou, então essas regras são cobertas apenas por testes unitários), hosts onion e falhas de TLS. Nenhum dinheiro foi enviado. Os hosts mudam, então esta é uma observação datada, não uma garantia de que algum host aceitará um pagamento. A sonda é `LivePayMailProof` em `core/src/test/.../paymail/` e só roda quando solicitada (`SIMPLYSATS_LIVE=1`); ela não faz parte da execução normal dos testes. O segundo resolvedor DNS sobre HTTPS (Quad9) responde sem um comprimento declarado; esse caminho é coberto por testes unitários, não por uma execução ao vivo.

Não suportados, embora as especificações existam: BRC-100 (a interface de carteira para apps, veja [O que ele não é](#is-not)), BRC-95 (BEEF atômico: os pagamentos são enviados como BEEF simples) e BRC-30 (formato estendido, removido do código).

## Diferenças em relação ao SimplyCash {#simplycash}

O SimplyCash era uma carteira BSV da Simply Cash Limited, publicada sob a licença MIT. Tinha uma forma curta e clara: um
saldo, um QR de recebimento grande, um menu pequeno e um fluxo de carteira a frio entre dois celulares. Sua última alteração de código foi em
2020-08-19 UTC (commit `773d541`; o código-fonte diz versão 0.0.99, e a última versão com tag é a v0.0.98), há mais de seis anos, e a sua pilha (Ionic 3, Angular 5,
Cordova Android 8.1) não consegue mais ser distribuída no Android atual. Ele também dependia de um servidor de sincronização próprio. O SimplySats existe
para dar a essa forma um lar mantido e redesenhado para o armazenamento a frio de BSV. As telas, o layout, a navegação e o fluxo
são mantidos. O código não: o SimplySats é escrito de novo em Kotlin, e nenhum arquivo de código-fonte, folha de estilo, imagem ou texto
do original é distribuído.

- **Manutenção.** SimplyCash (última linha de versão 0.0.99): Última alteração de código 2020-08-19 UTC; última versão com tag v0.0.98. SimplySats: Mantido.
- **Pilha do app.** SimplyCash: Ionic 3, Angular 5, Cordova (chaves em uma web view). SimplySats: Kotlin nativo e Jetpack Compose.
- **Dados da cadeia.** SimplyCash: Servidor de sincronização próprio; a xpub da carteira era enviada a ele na conexão. SimplySats: Servidores ElectrumX públicos de operadores diferentes, pelo Tor; a xpub nunca sai do celular.
- **Saldo.** SimplyCash: Como informado pelo servidor. SimplySats: Comprovado no celular contra cabeçalhos de bloco conferidos.
- **Rede.** SimplyCash: Direta. SimplySats: Offline em todo início, Tor por padrão.
- **Caminho de derivação.** SimplyCash: `m/44'/145'/0'`, campo de caminho de texto livre, uma derivação fora do padrão antes da 0.0.80. SimplySats: `m/44'/0'/0'` para a vida toda, sem campo de caminho.
- **Etapa de backup.** SimplyCash: Carteira criada em silêncio, podia receber na hora. SimplySats: Todas as palavras digitadas de volta antes do primeiro recebimento.
- **25ª palavra.** SimplyCash: Guardada ao lado das palavras. SimplySats: Nunca guardada.
- **Chaves em repouso.** SimplyCash: Chave tirada direto da senha, sem salt, sem verificação de integridade; uma chave constante quando a proteção estava desligada. SimplySats: Argon2id mais o hardware seguro do celular; sem "proteção desligada".
- **Armazenamento a frio.** SimplyCash: Um segundo celular rodando o app. SimplySats: Papel (nível 2) ou um assinador offline compatível (nível 3).
- **Segurança na restauração.** SimplyCash: Sem limite de endereços não usados. SimplySats: Nunca mais de 20 endereços não usados além do último pagamento comprovado.
- **Backup criptografado.** SimplyCash: Nenhum. SimplySats: Um arquivo age, legível em qualquer computador.
- **Chaves de papel.** SimplyCash: Varredura. SimplySats: Varredura de WIF e BIP 38 (dos dois tipos), somente moedas comprovadas.
- **PayMail.** SimplyCash: Envio e recebimento (`handle@simply.cash`). SimplySats: Somente envio, sem handle.
- **Removido.** Do SimplySats: pagamentos de comerciantes (BIP 270), contatos e notas, exportação de chave privada, compartilhamento social, envio rápido pela área de transferência, links para exploradores de blocos ativados por padrão (agora existe um Abrir no explorador opcional e desativado por padrão, veja Rede e privacidade), avisos e pedidos de atualização, notificações, o feed automático de preço em moeda fiduciária (você pode digitar a sua própria cotação), iOS.

Para trazer as suas moedas do SimplyCash, veja [Importar de outra carteira](#import-cash).

Tema: toda instalação começa em Escuro. O menu, depois Tema, oferece Seguir o celular, Claro e Escuro, e o app lembra a sua escolha. O Android só tem um tema escuro para todo o celular a partir do Android 10, então no Android 7, 8 e 9 Seguir o celular mostra sempre o tema claro. Limpar os dados do app volta a escolha para Escuro.

Copiar e colar: um toque longo copia um código de selo (o código completo), um endereço mostrado (o endereço completo), um nome PayMail ou o código de um pedido de pagamento (o link de pagamento). Um toque longo em um selo ampliado oferece Copiar código, Compartilhar imagem e Salvar imagem, um PNG com o código curto como nome e sem metadados. Colar funciona nos campos públicos (xpub, Inkan Checker, agenda de endereços, PayMail, endereço de envio e valores) e fica bloqueado nas palavras de recuperação, nas chaves privadas e nas senhas. Um valor em BSV com mais de 8 casas decimais é recusado. O ponto é a marca decimal; uma vírgula só agrupa milhares (1,000) e qualquer outra vírgula é recusada.

## Idiomas {#languages}

O app está em inglês, alemão, espanhol, francês, japonês, português, russo e chinês (simplificado). As
traduções são novas, e o app avisa isso. As palavras BIP 39 de uma carteira nova são sempre em inglês. Este manual segue o idioma do app e volta ao inglês quando não há tradução. Para relatar ou corrigir um problema de tradução, veja a página de traduções do repositório ([Mais documentação](#docs)).

## Como relatar um problema de segurança {#security-report}

Relate problemas de segurança de forma privada, pelo relato privado de vulnerabilidades do GitHub neste repositório
(Security, depois Report a vulnerability). Se não puder usá-lo, envie um e-mail para **SimplySats@protonmail.com** (ou ao autor em
**RexStarBSV@protonmail.com**). Não abra uma issue pública para um problema de segurança. Inclua a versão ou o
commit, o que você encontrou e como reproduzir. Nunca envie as suas palavras, chaves ou um arquivo de backup que contenha moedas reais.
O repositório tem uma página de política de segurança.

## Sem garantia, e a sua responsabilidade {#warranty}

O SimplySats é um software livre fornecido como está, sem garantia de nenhum tipo, como diz a licença MIT. Você é
responsável pelas suas palavras de recuperação, pela sua senha e pelos seus pagamentos. Palavras perdidas não podem ser recuperadas por ninguém, e os
pagamentos não podem ser revertidos. Confira cada endereço e cada valor antes de enviar, guarde bem o backup em papel, teste a sua
restauração com um valor pequeno antes de confiar nela e leia o que o app não faz no
modelo de segurança. O app mostra este mesmo aviso em Mais. O que o app coleta está
escrito no aviso de privacidade: nada. Veja também [Notas de segurança](#safety).

## Créditos e licenças {#credits}

O SimplySats é lançado sob a **licença MIT**, com duas linhas de direitos autorais:

```
Copyright (c) 2018 Simply Cash Limited
Copyright (c) 2026 RexStarBSV
```

- **SimplyCash** (MIT, Copyright (c) 2018 Simply Cash Limited): o SimplySats é um fork e redesenho dele. O layout das telas
  e o fluxo se baseiam na carteira Simply Cash. "Simply Cash" e "SimplyCash" são nomes dos seus donos, usados aqui apenas para
  dizer de onde veio o design. Nenhuma arte de marca, id de app ou chave de assinatura do original é usada.
- **O padrão aberto de selos Inkan (BRC-145)**: o motor em Kotlin está incorporado sem alterações em `inkan/`, sob a Apache
  License 2.0, com o seu LICENSE e NOTICE. Os vetores de conformidade dele são CC0. A marca Inkan não é usada.
- **age** v1.2.1 (filippo.io/age, BSD-3-Clause): a ferramenta de descriptografia incluída, compilada a partir do código-fonte, com a sua licença em
  `app/src/main/assets/decrypt/AGE-LICENSE.txt` e as licenças do código Go compilado nela em `GO-LICENSES.txt`.
- **Arti** (o Tor Project, MIT OR Apache-2.0) e todos os crates que ele usa, cada um sob a sua própria licença; a lista e todos os
  textos estão em THIRD-PARTY-NOTICES, gerado a partir de `tor-shim/Cargo.lock` por `tools/third_party_notices.py`.
- **Bouncy Castle** (licença estilo MIT); **AndroidX, Jetpack Compose, CameraX, Kotlin, kotlinx.coroutines, ZXing**
  (Apache-2.0); **desugar_jdk_libs** (GPL-2.0 com a Classpath Exception); **libyuv** dentro do CameraX (BSD-3-Clause).
- **A lista de palavras BIP 39 em inglês**, do python-mnemonic (MIT, Pavol Rusnak), e **as outras nove listas oficiais de palavras BIP 39**
  do bitcoin/bips (MIT), lidas apenas pela importação de outra carteira. **A lista de palavras do Electrum 1.x** (1626 palavras, MIT, Copyright (C) 2011 thomasv@gitorious), do Electrum, lida apenas por essa importação para as frases antigas do Electrum.
- **hbgnostic/simplycash-recovery** (MIT): o layout de chaves do SimplyCash, incluindo a derivação anterior à 0.0.80 e a
  chave de identidade em `/2/0`, foi conferido com a descrição e o código dele. Nenhum código dele está no SimplySats.

A lista completa de avisos de terceiros está em NOTICE, os textos das licenças estão em THIRD-PARTY-NOTICES,
e o app inclui os dois arquivos com a LICENSE: Mais > Sobre e licenças os mostra quando você toca nas linhas de licença e de bibliotecas.

## Mais documentação {#docs}

O repositório está em https://github.com/RexStarBSV/SimplySats. A pasta docs dele contém o guia completo do usuário e a referência técnica.

- Roteiro de governança: quem mantém o SimplySats hoje e como o controle deve se espalhar.
- Guia do usuário: instalar, atualizar e migrar, primeiros passos, criar uma carteira, mudar o nível de uma carteira, receber, o seu saldo, enviar, minhas moedas estão retidas,
  gastar a partir do papel, assinador offline (desligado nesta versão),
  backups, ler o seu backup em papel, Inkan Checker, restaurar, importar uma carteira, varredura de uma chave de papel,
  importar de outra carteira, rede,
  idiomas, modelo de segurança,
  solução de problemas e perguntas frequentes.
- Referência técnica: chaves e caminhos, cabeçalhos,
  provas e estados, consultas e privacidade,
  regras de lacuna, gastos,
  formato do arquivo de backup, formato de comunicação do nível 3 (desligado nesta versão),
  formatos de armazenamento, vetores gold,
  build e versões, manutenção.

Voltar ao topo: [Conteúdo](#contents).
