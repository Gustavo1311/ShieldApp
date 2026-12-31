# Novidades

A seção mais nova fica no topo. Ao gerar uma versão, o CI usa a primeira seção como texto da Release
(o título "Nova versão" vira "build-N"), e o sistema mostra esses itens ao avisar que há atualização.

## Nova versão
### pt
- Ajustes > Sobre: "Apagar tudo e reinstalar" virou "Restaurar". Ele mostra o que será apagado (contas, fotos e vídeos, arquivos, emails, cofre, programas instalados, digitais, discos e ajustes), oferece fazer um backup antes e pede a senha. O sistema se restaura sozinho, sem baixar nada de novo, e os backups da pasta Backup passam para a primeira conta criada depois
- Email: o login do Outlook / Hotmail e do Gmail já vem configurado no sistema, sem senha de app. Um administrador ainda pode trocar os IDs em /etc/shield/email-oauth.conf
- Véu: no menu, tocar e segurar Downloads (e os outros ícones) não vibra mais; só o Bloqueador de anúncio tem opções ao segurar
- Véu: o histórico vazio mostra um ícone no centro e "Nenhum histórico encontrado"
- Véu: em Rede Tor, o texto agora diz "Ative a rede tor para navegar em segurança", e em Torrent saiu o texto do topo
### en
- Settings > About: "Erase everything and reinstall" became "Restore". It shows what will be erased (accounts, photos and videos, files, emails, vault, installed programs, fingerprints, disks and settings), offers a backup first and asks for the password. The system restores itself without downloading anything again, and the backups in the Backup folder go to the first account created afterwards
- Email: the Outlook / Hotmail and Gmail logins come set up in the system, without an app password. An administrator can still change the IDs in /etc/shield/email-oauth.conf
- Véu: in the menu, touching and holding Downloads (and the other icons) no longer vibrates; only the Ad blocker has options when held
- Véu: the empty history shows an icon in the center and "No history found"
- Véu: in Tor network, the text now says "Turn on the tor network to browse safely", and the text at the top of Torrent is gone

## build-384
### pt
- O app Vídeo saiu do sistema: os vídeos ficam e tocam na Galeria, com os mesmos controles (voltar e avançar 10 segundos, velocidade, repetir e tela cheia) e continuando de onde pararam. Vídeos abertos no Arquivos e no Email também tocam na Galeria
- Câmera: durante a gravação, o botão de parar ficou menor: um anel com um quadradinho vermelho no meio, e não mais um quadrado vermelho do tamanho do botão
### en
- The Video app left the system: videos stay and play in the Gallery, with the same controls (back and forward 10 seconds, speed, repeat and full screen) and continuing where they stopped. Videos opened in Files and Email also play in the Gallery
- Camera: while recording, the stop button is smaller: a ring with a small red square in the middle, no longer a red square the size of the button

## build-358
### pt
- Shield Backup: restaurar pede a chave de segurança toda vez. A chave continua aparecendo uma vez, ao fazer o backup, e o sistema não guarda mais nenhuma (a lista que a versão anterior guardou é apagada)
- Shield Backup: o aviso "Restaurar agora?" ficou só com o título, e os botões Cancelar e Restaurar ficam lado a lado
- Shield Backup: na sincronização automática, "Selecionar items de backup" abre a mesma lista de "Fazer backup", com o botão Escolher. O que vai nos backups automáticos fica separado do que é escolhido em "Fazer backup"
- Shield Backup: "O que restaurar" mostra a data do backup, e não mais um número
- Email: Outlook / Hotmail entra pela página da Microsoft, aberta dentro do próprio Email
- Email: o Gmail pode entrar pela página do Google no Véu, sem senha de app nem verificação em duas etapas. O JavaScript do Véu liga só nessa janela e desliga ao voltar, com um aviso. Se o Google recusar o Véu, "Usar senha de app" continua lá
- Email: o login da Microsoft e do Google precisa do ID do app registrado em cada um, em /etc/shield/email-oauth.conf (microsoft.id, google.id e google.secret). Sem ele, o Email avisa que o login não está configurado
### en
- Shield Backup: restoring asks for the security key every time. The key still shows once, when the backup is made, and the system no longer keeps any (the list the previous version kept is erased)
- Shield Backup: the "Restaurar agora?" notice has only its title, and the Cancel and Restore buttons are side by side
- Shield Backup: in automatic sync, "Select backup items" opens the same list as "Back up", with the Choose button. What goes into automatic backups is kept apart from what is chosen in "Back up"
- Shield Backup: "What to restore" shows the date of the backup, no longer a number
- Email: Outlook / Hotmail signs in through the Microsoft page, opened inside Email itself
- Email: Gmail can sign in through the Google page in Véu, with no app password or 2-step verification. Véu's JavaScript turns on only in that window and off when coming back, with a notice. If Google refuses Véu, "Use an app password" is still there
- Email: signing in with Microsoft and Google needs the ID of the app registered with each, in /etc/shield/email-oauth.conf (microsoft.id, google.id and google.secret). Without it, Email says the sign-in is not set up

## build-344
### pt
- Shield Backup: em "Fazer backup" nada vem marcado e a marca azul à direita saiu: um item entra no backup pelo que é escolhido nele (as caixas das partes, ou o que for tocado na Galeria e em Arquivos). "Tirar tudo" virou "Remover tudo"
- Shield Backup: escolher uma foto dentro de um álbum da Galeria (ou tocar em Selecionar ou Cancelar) volta para o backup, e não mais para o início da Galeria
- Shield Backup: o sistema guarda a chave de cada backup feito ou aberto no aparelho, e restaurar de novo não pede a chave. Ela só é pedida depois de reinstalar o app, resetar o sistema ou num backup de outro aparelho
- Shield Backup: ao restaurar, aparece embaixo da barra o que está voltando (o arquivo ou o ajuste, com "…" quando o nome é grande)
- Shield Backup: em "Restaurar dados", segure um backup para selecionar e excluir os backups anteriores; um aviso confirma antes de apagar de vez
- Shield Backup: a restauração não trava mais. Os registros do próprio Shield Backup (a pasta oculta .cache) entravam em Arquivos e podiam tomar o lugar do registro da restauração. Escolher nada em Arquivos ou na Galeria deixa o item de fora, em vez de levar tudo
- Shield Backup: "Atualizações do sistema" e "shieldUI", que são do próprio sistema, não aparecem mais na lista
### en
- Shield Backup: in "Back up" nothing comes checked and the blue mark on the right is gone: an item goes into the backup by what is chosen in it (the boxes of its parts, or what is tapped in Gallery and Files). "Tirar tudo" became "Remove all"
- Shield Backup: choosing a photo inside a Gallery album (or tapping Select or Cancel) goes back to the backup, no longer to the start of the Gallery
- Shield Backup: the system keeps the key of every backup made or opened on the device, and restoring again does not ask for it. It is asked only after reinstalling the app, resetting the system or for a backup from another device
- Shield Backup: while restoring, what is coming back shows below the bar (the file or the setting, with "…" when the name is long)
- Shield Backup: in "Restore data", hold a backup to select and delete earlier backups; a notice confirms before deleting for good
- Shield Backup: restoring no longer hangs. Shield Backup's own logs (the hidden .cache folder) went into Files and could take the place of the restore's log. Choosing nothing in Files or Gallery leaves the item out, instead of taking everything
- Shield Backup: "System updates" and "shieldUI", which belong to the system itself, no longer show in the list

## build-336
### pt
- Shield Backup: a chave de segurança agora tem números e aparece numa linha só, sem espaços (arraste para o lado para ver o resto), com "Copiar" em azul em cima e os botões Cancelar e Prosseguir lado a lado. Prosseguir mostra "Lembre-se": sem a chave não dá para restaurar. "Anotei a chave" começa o backup, sem precisar digitar os últimos caracteres
- Shield Backup: toda conta faz o backup da própria senha (Conta) sem administrador; só administradores levam as outras contas do aparelho (Contas). Ao restaurar sem administrador, volta o que é da pessoa; Privacidade, Contas e o idioma do aparelho precisam de um administrador
- Shield Backup: depois de restaurar, aparece "É necessário reiniciar" com o botão Reiniciar. Na volta, o sistema aplica o que é do aparelho todo antes de terminar a animação de início
- Arquivos: tocar num backup (.sbk) abre um menu com Copiar e Compactar, em vez de abrir o arquivo nas notas
- Galeria: as fotos voltaram a aparecer na grade; estavam cinza e só apareciam ao tocar
### en
- Shield Backup: the security key now has digits and shows on a single line, without spaces (drag sideways to see the rest), with a blue "Copy" above it and the Cancel and Continue buttons side by side. Continue shows "Remember": without the key nothing can be restored. "I wrote down the key" starts the backup, with no need to type the last characters
- Shield Backup: every account backs up its own password (Account) without an administrator; only administrators take the other accounts of the device (Accounts). Restoring without an administrator brings back what is the person's; Privacy, Accounts and the language of the device need an administrator
- Shield Backup: after restoring, "A restart is needed" shows with the Restart button. On the way back, the system applies what belongs to the whole device before the start animation ends
- Files: tapping a backup (.sbk) opens a menu with Copy and Compress instead of opening the file in the notes
- Gallery: photos show in the grid again; they were gray and only appeared when tapped

## build-326
### pt
- Shield Backup: Véu, os ajustes do sistema e os outros apps mostram as suas partes logo abaixo do nome, na própria página, com caixas quadradas e "Selecionar tudo"; a lista que abria embaixo saiu
- Shield Backup: tocar num arquivo (ou numa foto) volta direto para o backup, e embaixo de Arquivos (ou Galeria) aparece a lista do que foi escolhido, com um X para tirar cada item. Na tela de escolha ficam os botões Cancelar e Selecionar
- Shield Backup: "Sincronização automática" na tela inicial: escolha a frequência (24 horas, 1 Semana, 1 Mês ou Personalizado, a cada N dias). O sistema faz o backup sozinho com uma chave guardada na sua conta, substitui o anterior (Backup/automatico.sbk) e avisa por notificação; com o Shield App fechado na hora, ele é feito quando o app abre. "Fazer agora" faz na hora
- Shield Backup: os ajustes do sistema agora são Aparência (tema, cor, papel de parede e tamanho do texto), Conta (a senha da conta), Contas (as outras contas do aparelho), Idioma e região (idioma, fuso, formato da hora e primeiro dia da semana) e Privacidade. Conta e Contas pedem a senha de um administrador; ao restaurar, as contas que faltam são criadas com a senha que tinham, e as que existem não mudam
- Arquivos: segurar um arquivo ou pasta mostra uma marca redonda em cada linha, com Cancelar e "Selecionar tudo" no topo
- Galeria: a marca quadrada aparece só segurando uma foto ou álbum, com Cancelar e "Selecionar tudo" no topo
### en
- Shield Backup: Véu, the system settings and the other apps show their parts right below their name, on the page itself, with square boxes and "Select all"; the list that opened at the bottom is gone
- Shield Backup: tapping a file (or a photo) goes straight back to the backup, and below Files (or Gallery) the list of what was chosen shows, with an X to remove each item. The choosing screen has the Cancel and Select buttons
- Shield Backup: "Automatic sync" on the home screen: choose the frequency (24 hours, 1 Week, 1 Month or Custom, every N days). The system makes the backup by itself with a key kept in your account, replaces the previous one (Backup/automatico.sbk) and tells you in a notification; if Shield App is closed at that time, it is made when the app opens. "Back up now" makes it right away
- Shield Backup: the system settings are now Appearance (theme, color, wallpaper and text size), Account (the account password), Accounts (the other accounts of the device), Language and region (language, time zone, hour format and first day of the week) and Privacy. Account and Accounts ask for an administrator password; when restoring, missing accounts are created with the password they had, and existing ones do not change
- Files: holding a file or folder shows a round mark on every row, with Cancel and "Select all" at the top
- Gallery: the square mark shows only when holding a photo or album, with Cancel and "Select all" at the top

## build-316
### pt
- Véu: as imagens agora carregam sozinhas, depois que a página aparece, de cima para baixo (em Ajustes dá para desligar "Carregar imagens" e voltar ao toque para carregar)
- Véu: passa a mostrar imagens WebP (as fotos do Instagram e do Facebook), desenhos SVG (logos e ícones, em arquivo ou dentro da página), imagens de fundo do CSS (com posição, tamanho e repetição, como nos ícones em sprite) e escolhe o tamanho certo em srcset e <picture>
- Véu: o DuckDuckGo voltou a aparecer: o estilo de <noscript> que escondia a página inteira com o JavaScript ligado não vale mais, e uma página que fica vazia com os scripts abre a versão sem scripts indicada por ela. O desafio de "escolha os quadrados" agora mostra as fotos, e a foto escolhida ganha borda e marca azuis
- Véu: campos de texto e botões com display:block (comuns em telas de login, como as do Instagram e do Facebook) agora aparecem; antes ficavam como caixas vazias. O JavaScript ganhou URLSearchParams e document.currentScript. O login desses sites aparece, mas ainda pode não funcionar por completo
- Véu: Ajustes > Torrent não tem mais "Ativar torrent": o torrent já vem ligado. No primeiro torrent aparece uma vez o aviso de que os outros participantes veem o seu IP
- Shield Backup: em Arquivos e na Galeria, o que é escolhido ganha borda azul e uma marca quadrada azul, e há "Selecionar tudo" e "Tirar tudo" em cada tela de escolha
- Shield Backup: tocar em Arquivos abre a tela inicial do gerenciador (Downloads, Mídia, Documentos e as suas pastas), já no modo de escolha
- Shield Backup: o Véu, os ajustes do sistema e os outros apps abrem uma lista embaixo com caixas quadradas e o nome ao lado, com "Selecionar tudo" e Pronto
### en
- Véu: pictures now load by themselves, after the page shows, from the top down (in Settings, "Load images" can be turned off to go back to tap to load)
- Véu: now shows WebP pictures (the photos of Instagram and Facebook), SVG drawings (logos and icons, in files or inside the page), CSS background pictures (with position, size and repeat, like sprite icons) and picks the right size in srcset and <picture>
- Véu: DuckDuckGo shows again: the <noscript> style that hid the whole page with JavaScript on no longer applies, and a page left empty by its scripts opens the version without scripts it points to. The "choose the squares" challenge now shows its photos, and a chosen photo gets a blue frame and check
- Véu: text fields and buttons with display:block (common on login screens, like Instagram's and Facebook's) now show; before they were empty boxes. JavaScript gained URLSearchParams and document.currentScript. The login of these sites shows, but may still not fully work
- Véu: Settings > Torrent no longer has "Turn on torrent": torrent is on from the start. The first torrent shows once the warning that the other peers see your IP
- Shield Backup: in Files and Gallery, what is chosen gets a blue frame and a blue square check, and every choosing screen has "Select all" and "Clear all"
- Shield Backup: tapping Files opens the home screen of the file manager (Downloads, Media, Documents and your folders), already choosing
- Shield Backup: Véu, the system settings and the other apps open a list at the bottom with square boxes and the name beside them, with "Select all" and Done

## build-310
### pt
- Shield Backup: aplicativo novo que copia os arquivos, os dados dos aplicativos e os ajustes do sistema de uma conta para um arquivo cifrado na pasta Backup. Na primeira vez, mostra as boas-vindas, pede a conta (outra conta precisa da senha de um administrador) e procura tudo o que há para copiar
- Shield Backup: em "Fazer backup", cada item tem ícone, tamanho e uma marca para tirar ou pôr. Galeria e Arquivos abrem o próprio app para escolher fotos, álbuns, pastas e arquivos ("Usar no backup"); o Véu e os outros apps mostram uma lista embaixo (favoritos, histórico, atalhos, ajustes, bloqueador, torrents)
- Shield Backup: antes de copiar, aparece uma chave de segurança de 20 letras e símbolos, a única forma de abrir o backup, confirmada pelos 4 últimos caracteres. O andamento aparece na tela e numa notificação, com Cancelar
- Shield Backup: "Restaurar dados" lista os backups da pasta Backup, pede a chave e deixa escolher o que volta; favoritos, histórico e atalhos do Véu são somados aos de agora. Com a chave errada ou o arquivo alterado, nada é escrito. O backup abre também em outro aparelho
- Véu: na página de um site, puxar para baixo no topo mostra um ícone que gira e recarrega a página ao soltar
- Véu: o JavaScript ganhou ArrayBuffer, arrays tipados (Uint8Array e outros), DataView, TextEncoder/TextDecoder e crypto.getRandomValues; geradores e funções async agora param de verdade em yield e await; scripts de até 8 MB. No Instagram, todos os scripts da página inicial já rodam sem erro, mas a página ainda não aparece
- Sistema: os botões de navegação do Android ficam sempre escondidos; arraste da borda da tela para mostrá-los por alguns segundos
### en
- Shield Backup: new app that copies the files, app data and system settings of an account into an encrypted file in the Backup folder. The first time, it shows a welcome, asks for the account (another account needs an administrator password) and looks for everything there is to copy
- Shield Backup: in "Back up", each item has an icon, size and a mark to leave it out or add it. Gallery and Files open the app itself to choose photos, albums, folders and files ("Use in the backup"); Véu and the other apps show a list at the bottom (bookmarks, history, shortcuts, settings, blocker, torrents)
- Shield Backup: before copying, a security key of 20 letters and symbols appears, the only way to open the backup, confirmed by its last 4 characters. The progress shows on the screen and in a notification, with Cancel
- Shield Backup: "Restore data" lists the backups in the Backup folder, asks for the key and lets you choose what comes back; Véu bookmarks, history and shortcuts are added to the current ones. With the wrong key or a changed file, nothing is written. The backup also opens on another device
- Véu: on a site, pulling down at the top shows an icon that spins and reloads the page when released
- Véu: JavaScript gained ArrayBuffer, typed arrays (Uint8Array and others), DataView, TextEncoder/TextDecoder and crypto.getRandomValues; generators and async functions now really pause at yield and await; scripts up to 8 MB. On Instagram, every script of the home page now runs without errors, but the page does not show yet
- System: the Android navigation buttons always stay hidden; swipe from the edge of the screen to show them for a few seconds

## build-284
### pt
- Sistema: o menu de inicialização (Shield Boot) ficou em cartões com ícones coloridos, com a logo no topo e o núcleo e o modo no rodapé
- Sistema: uma barra fina no canto esquerdo da tela simula os botões do aparelho. Arraste-a para a direita: energia (toque bloqueia, segure abre o menu de energia), volume +, volume − e recuperação. Segure volume + e volume − juntos por 4 segundos para forçar o reinício
- Sistema: se o Shield OS não conseguir iniciar duas vezes seguidas, a próxima partida abre sozinha a Recuperação do Shield Boot, com o motivo e as opções iniciar normalmente, modo de segurança e núcleo de reserva. A tela de erro do núcleo ganhou o botão Recuperação
- Sistema: "Atualizar agora" pede a senha e instala na hora, sem abrir o Centro de atualização; uma notificação fixa mostra a instalação e, com partes novas do sistema, o Shield OS pergunta se quer reiniciar. Tocar em "Atualizações disponíveis" abre o aviso com as novidades
- Monitor: mostra quanto o Shield OS usa de memória e a lista "Por aplicativo", do maior para o menor: o Tor e os programas Java medidos pelo Android, e as janelas (como cada aba do Véu) estimadas
- Véu: num site, a barra de pesquisa some ao rolar a página para baixo e volta ao rolar para cima
- Véu: enquanto o site carrega, uma barra amarela fina embaixo da barra de pesquisa mostra o andamento, no lugar do texto "Carregando"; o botão de recarregar vira um X para parar
- Véu: o JavaScript sem restrição agora tem fetch, XMLHttpRequest, cookies e localStorage (guardado por site; nas abas anônimas, só até fechar a aba; Apagar histórico apaga), async/await e módulos (import e export). É a primeira etapa para sites como Instagram e Facebook, que ainda podem não funcionar
### en
- System: the boot menu (Shield Boot) now uses cards with colored icons, with the logo at the top and the kernel and mode at the bottom
- System: a thin bar on the left edge of the screen stands in for the device buttons. Drag it to the right: power (tap locks, hold opens the power menu), volume +, volume − and recovery. Hold volume + and volume − together for 4 seconds to force a restart
- System: if Shield OS cannot start twice in a row, the next start opens the Shield Boot recovery by itself, with the reason and the options start normally, safe mode and backup kernel. The kernel error screen got a Recovery button
- System: "Update now" asks for the password and installs at once, without opening the Update Center; a notification that stays shows the install and, with new system parts, Shield OS asks whether to restart. Tapping "Updates available" opens the message with the news
- Monitor: shows how much memory Shield OS uses and the list "By app", largest first: Tor and Java programs measured by Android, and the windows (like each Véu tab) estimated
- Véu: on a site, the search bar hides while scrolling down and comes back when scrolling up
- Véu: while a site loads, a thin yellow bar under the search bar shows the progress, instead of the text "Loading"; the reload button becomes an X to stop
- Véu: unrestricted JavaScript now has fetch, XMLHttpRequest, cookies and localStorage (kept per site; in anonymous tabs only until the tab closes; Delete history erases it), async/await and modules (import and export). It is the first step for sites like Instagram and Facebook, which may still not work

## build-250
### pt
- Sistema: novo carregador de inicialização Shield Boot. Ao ligar, mostra qual núcleo vai iniciar (o do pacote, com a assinatura conferida, ou a reserva do app e o motivo); toque e segure para abrir o menu: iniciar normalmente, modo de segurança (só o que veio com o sistema, até reiniciar), núcleo de reserva do app e recuperação (reparar o sistema mantendo contas, arquivos e cofre, ou apagar tudo)
- Sistema: a inicialização agora é animada, com a logo e o nome do Shield OS em fundo preto, também ao reiniciar
- Sistema: as notificações aparecem no topo da tela por alguns segundos, mesmo com o app aberto; ao abrir o painel elas ficam só na lista. Arraste uma notificação para o lado para apagá-la; as fixas voltam ao lugar
- Sistema: com o tema escuro desligado, o painel e as notificações ficam claros, com textos pretos
- Véu: Ajustes > Geral > Tema abre "Tema do navegador" no centro, com círculos que ficam azuis: Claro, Escuro ou Manter tema do sistema
- Véu: a notificação do Tor mostra a porcentagem até conectar, também no topo da tela
- Véu: a tela Rede Tor explica no topo: "Ativar a rede tor para navegar em segurança."
- Véu: o Tor agora vem desligado, e os sites veem o seu endereço IP. Ative em Ajustes > Rede Tor > Ativar tor. As abas anônimas continuam sempre pelo Tor
- Véu: Ativar tor conecta na hora e mostra as opções do Tor; uma notificação fixa no painel diz "Conectando à rede tor" ou "Conectado à rede tor". Se o Tor falhar, nada passa para a conexão direta
- Véu: Ajustes > Geral > Tema: claro, com textos pretos, escuro, cinza com textos brancos, ou igual ao sistema. Vale para todo o navegador, também para o histórico da barra de pesquisa
- Véu: o botão + da página inicial pergunta o nome e o link do atalho no centro da tela
- Véu: novas descrições das opções de Ativar javascript
- Véu: trocar o país de saída ou as pontes vale para todas as abas, e fechar o Véu encerra o Tor
### en
- System: new boot loader Shield Boot. At start it shows which kernel will start (the one of the package, with its signature checked, or the backup in the app and why); touch and hold to open the menu: start normally, safe mode (only what came with the system, until restarting), backup kernel of the app and recovery (repair the system keeping accounts, files and the vault, or erase everything)
- System: starting is now animated, with the logo and the name of Shield OS on black, also when restarting
- System: notifications show at the top of the screen for a few seconds, even with the app open; opening the panel leaves them only in the list. Drag a notification to the side to clear it; the ones that stay come back
- System: with the dark theme off, the panel and the notifications are light, with black text
- Véu: Settings > General > Theme opens "Browser theme" in the center, with circles that turn blue: Light, Dark or Keep the system theme
- Véu: the Tor notification shows the percentage until connected, also at the top of the screen
- Véu: the Tor network screen explains at the top: "Turn on the tor network to browse safely."
- Véu: Tor is now off by default, and sites see your IP address. Turn it on in Settings > Tor network > Turn on Tor. Anonymous tabs still always use Tor
- Véu: Turn on Tor connects at once and shows the Tor options; a notification that stays in the panel says "Connecting to the Tor network" or "Connected to the Tor network". If Tor fails, nothing goes to the direct connection
- Véu: Settings > General > Theme: light, with black text, dark, gray with white text, or the same as the system. It covers the whole browser, the history of the search bar included
- Véu: the + button of the home page asks the name and the link of the shortcut in the center of the screen
- Véu: new descriptions of the Enable JavaScript options
- Véu: changing the exit country or the bridges reaches every tab, and closing Véu ends Tor

## build-219
### pt
- Sistema: o núcleo agora vem no pacote shield-kernel e é atualizado pela central de atualizações, sem app novo; vale depois de reiniciar. O app guarda uma cópia de reserva e volta para ela sozinho se o núcleo do pacote não iniciar. Configurações > Sobre mostra qual está em uso
- Sistema: as traduções e os ícones da interface vêm no pacote shield-base; textos e ícones novos chegam sem app novo
- Sistema: Configurações e Instalador vêm nos pacotes app-settings e app-installer; o app guarda uma cópia, usada se o pacote faltar
- Sistema: a interface (janelas, barra, tela de bloqueio) vem no pacote shield-shell e é atualizada sem app novo; vale depois de reiniciar
- Véu: torrent, sempre direto e nunca pelo Tor. Ajustes > Torrent tem ativar (com o aviso de que os outros participantes veem o seu IP), limites de download e de upload, máximo de conexões, enviar enquanto baixa, DHT e abrir magnet; links magnet e arquivos .torrent baixam para a pasta de download, e Download mostra o progresso (toque pausa ou continua). Novo comando torrent; sudo fw p2p off proíbe o torrent no sistema
- Véu: em Download, arraste um arquivo para o lado para mandá-lo para a Lixeira
- Véu: Favoritos vazio mostra "Nenhum favorito salvo" no centro, com o ícone em cima
- Véu: Permissões de sites vazia mostra "Nenhum site com permissões permitidas" no centro; tocar num site mostra as permissões dele em interruptores, e desligar a última tira o site da lista
- Véu: o nível de segurança conta todas as opções e a barra enche na cor do nível
- Véu: com a barra de pesquisa em foco, o histórico fica todo em preto
- Véu: a tela Download mostra só os arquivos, do mais novo para o mais antigo, com um ícone para cada formato, a hora e o tamanho; vazia, mostra "Nenhum download baixado" no centro
- Véu: a Pasta de download é escolhida no app Arquivos, e Ver arquivos baixados mostra só essa pasta
- Véu: telas de Pesquisa, Privacidade e segurança e Bloqueador de anúncios sem os textos que sobravam
- Véu: os círculos dos ícones do menu ficaram cinza muito escuro em vez de pretos
- Véu: ao tocar na barra de pesquisa, a tela e a barra de status ficam brancas e o histórico e os favoritos ficam em preto (tema claro)
- Véu: Ajustes > Downloads tem a Pasta de download (escolha onde salvar) e Ver arquivos baixados abre o app Arquivos nessa pasta
- Véu: os menus Abas e Página inicial saíram dos Ajustes
- Véu: em Privacidade e segurança, Modo somente HTTPS (site sem HTTPS não abre) e Permitir captura de tela (nas abas, nas anônimas ou em ambas); saiu "Carregar as imagens desta página"
- Sistema: os programas escolhem as cores da própria janela e da barra de status, se a tela pode ser capturada e podem abrir outros apps; essas mudanças passam a chegar só com a atualização dos pacotes
- Véu: nos Ajustes, o nome da tela fica grande no topo, ao lado do botão Voltar, no lugar do texto pequeno
- Véu: em Pesquisa, "Buscador" virou "Mecanismo de pesquisa" e cada site de busca tem o seu ícone
- Véu: Sugestões de pesquisa (o mecanismo sugere enquanto você digita, pelo Tor; vem desligada) e Sugestões de histórico e favoritos
- Véu: em Privacidade e segurança, uma barra vermelha, amarela e verde mostra o nível (Sem segurança, Seguro, Muito seguro) e o que o baixa
- Véu: Permissões de sites (tirar o JavaScript ou os anúncios permitidos de um site), Ativar cookies e DNS seguro (na conexão direta, os endereços por DNS sobre HTTPS)
- Véu: Ativar javascript abre um menu no centro: sem restrição (roda por completo em todos os sites) ou com restrição (sem scripts de outros sites, senhas, abas e relógio preciso)
- Véu: "Ativar digital ao abrir o navegador" e "Ativar digital nas abas anônimas"; os textos longos das listas quebram a linha
- Véu: ao tocar na barra de pesquisa, um fundo cinza mostra os favoritos e o histórico, cada um com o ícone do site, o nome, o endereço e a hora; o que você digita filtra a lista
- Véu: dentro de uma página, a barra de pesquisa tem uma estrela no começo para salvar nos favoritos e um botão de recarregar no fim; a barra ficou mais baixa e sem o ícone de pesquisar (o Enter abre)
- Véu: botão Início na barra inferior, ao lado do Avançar, que volta para a página inicial
- Véu: o menu abre logo acima da barra inferior, em vez de cobrir a tela toda
- Véu: o ícone do Instagram ficou do tamanho dos outros atalhos
- Véu: ao tocar na barra de pesquisa, a página fica cinza e a barra inferior some
- Véu: o menu é uma grade com Favoritos, Histórico, Bloqueador de anúncio, Download, Conta e Ajustes, e uma seta para baixo que o fecha; imagens, JavaScript, conexão direta, nova identidade e Sobre ficam em Ajustes
- Véu: no gerenciador de abas, os botões "Abas" e "Anônimas" ficam alinhados
- Véu: no menu, Desktop (mostra as páginas como num computador) e Localizar na página (destaca e percorre o texto procurado)
- Véu: o menu tem cantos mais arredondados, os ícones ficam dentro de um círculo preto e os nomes ficam centralizados embaixo deles
- Véu: os ícones dos atalhos da página inicial ficam todos do mesmo tamanho, inclusive os que você adiciona
- Véu: no gerenciador de abas, "Anônimas" passou a se chamar "Anônimo"
- Véu: ao tocar na barra de pesquisa, a tela inteira fica cinza
- Véu: o Histórico tem o mesmo visual das sugestões da barra de pesquisa, separado por dia, e o botão Apagar histórico fica fixo embaixo, no centro
- Véu: arraste uma sugestão ou uma visita do histórico para qualquer lado para apagar (aparece um fundo vermelho)
- Atualizações: só os aplicativos que mudaram recebem uma versão nova; antes, cada versão do sistema atualizava todos os aplicativos
- Véu: o fundo cinza da barra de pesquisa e do Histórico ficou mais escuro, para não parecer branco; a barra inferior do menu ficou branca
- Véu: no menu, Desktop e Localizar na página ficam verdes quando estão ligados, e cinza na página inicial (só funcionam numa página)
- Véu: os Ajustes foram divididos em categorias: Geral, Privacidade e segurança, Bloqueador de anúncios, Rede Tor e Downloads
- Véu: impressão digital (ou o bloqueio de tela do aparelho) para abrir o Véu, ou só para as abas anônimas
- Véu: bloqueador de anúncios com liga/desliga, permitir anúncios num site, ver o que foi bloqueado na página, uma lista própria de domínios bloqueados e ocultar avisos de cookies; o botão do menu abre essas opções
- Véu: Rede Tor com o estado da conexão, país de saída, pontes (endereço:porta) e Reconectar; quem monta e confere a configuração do Tor é o próprio Shield OS
- Véu: abrir páginas no modo desktop, carregar imagens sempre, apagar o histórico ao fechar e salvar arquivos sem perguntar
- Véu: Ajustes viraram menus por categoria (Geral, Página inicial, Pesquisa, Abas, Privacidade e segurança, Bloqueador de anúncios, Rede Tor e Downloads); cada um abre a sua tela
- Véu: a barra de pesquisa só aparece na página inicial e nos sites; nas outras telas o topo tem Voltar e o nome da tela
- Véu: Pesquisa com a escolha do buscador (DuckDuckGo, Startpage, Mojeek ou Brave Search) e as sugestões da barra liga/desliga; Página inicial com mostrar os atalhos do Véu; Abas com fechar todas e fechar as anônimas junto com a última aba normal
- Véu: no menu, um toque no Bloqueador de anúncio liga e desliga (verde quando ligado); as opções ficam em Ajustes > Bloqueador de anúncios
- Véu: bloquear anúncios que abrem outra aba (links e scripts que levam a anúncios, e janelas abertas pela página)
- Véu: no topo do Bloqueador, um gráfico do que foi bloqueado nos últimos 7 dias, os totais e os sites com mais bloqueios (abas anônimas não entram na conta)
- Véu: na página inicial, Desktop e Localizar na página ficam com o ícone quase apagado
- Python: o comando python (e python3) no Terminal com spi install python: um Python 3 feito do zero, com classes, exceções, f-strings, arquivos, input() e os módulos math, random, time, sys, os, json, string, functools e itertools (man python)
- Véu: a barra inferior voltou a ser cinza, o menu tem fundo branco, e Desktop e Localizar ficam num cinza mais escuro com o ícone quase invisível quando não dá para usar
- Véu: tocar e segurar o Bloqueador de anúncio no menu abre as opções dele
- Véu: o próprio navegador escolhe as cores das barras, do menu e dos círculos; as próximas mudanças de visual chegam só com a atualização do Véu
### en
- System: the kernel now comes in the package shield-kernel and is updated by the update center, without a new app; it applies after restarting. The app keeps a backup copy and goes back to it by itself if the kernel of the package does not start. Settings > About shows which one is in use
- System: the translations and the icons of the interface come in the package shield-base; new texts and icons arrive without a new app
- System: Settings and Installer come in the packages app-settings and app-installer; the app keeps a copy, used if the package is missing
- System: the interface (windows, bar, lock screen) comes in the package shield-shell and is updated without a new app; it applies after restarting
- Véu: torrent, always direct and never through Tor. Settings > Torrent has turn on (with the warning that the other participants see your IP), download and upload limits, maximum connections, upload while downloading, DHT and open magnet; magnet links and .torrent files download to the download folder, and Download shows the progress (a tap pauses or resumes). New torrent command; sudo fw p2p off forbids torrent on the system
- Véu: in Download, swipe a file to the side to send it to the Trash
- Véu: empty Favorites shows "No saved favorites" in the center, with the icon above
- Véu: empty Site permissions shows "No sites with allowed permissions" in the center; tapping a site shows its permissions as switches, and turning the last one off removes the site from the list
- Véu: the security level counts all the options and the bar fills in the color of the level
- Véu: with the search bar focused, the history is all black
- Véu: the Download screen shows only the files, newest first, with an icon for each format, the time and the size; when empty, it shows "No downloads yet" in the center
- Véu: the Download folder is chosen in the app Files, and See downloaded files shows only that folder
- Véu: the Search, Privacy and security and Ad blocker screens without the extra texts
- Véu: the circles of the menu icons are a very dark gray instead of black
- Véu: tapping the search bar turns the screen and the status bar white, and the history and favorites black (light theme)
- Véu: Settings > Downloads has the Download folder (choose where to save) and See downloaded files opens the app Files in it
- Véu: the Tabs and Home page menus left the Settings
- Véu: in Privacy and security, HTTPS-only mode (a site without HTTPS does not open) and Allow screenshots (in tabs, anonymous tabs or both); "Load the images of this page" was removed
- System: programs choose the colors of their window and of the status bar, whether the screen can be captured, and can open other apps; such changes now come with package updates only
- Véu: in Settings, the name of the screen is big at the top, next to the Back button, instead of the small text
- Véu: in Search, "Search engine" lists each engine with its icon
- Véu: Search suggestions (the engine suggests as you type, through Tor; off at first) and History and favorites suggestions
- Véu: in Privacy and security, a red, yellow and green bar shows the level (Not secure, Secure, Very secure) and what lowers it
- Véu: Site permissions (remove the JavaScript or the ads allowed on a site), Enable cookies and Secure DNS (on the direct connection, addresses by DNS over HTTPS)
- Véu: Enable JavaScript opens a menu in the center: unrestricted (runs fully on every site) or restricted (no scripts of other sites, passwords, tabs or precise clock)
- Véu: "Enable fingerprint when opening the browser" and "Enable fingerprint in anonymous tabs"; long texts in lists break the line
- Véu: tapping the search bar shows the favorites and the history on a gray background, each with the icon of the site, its name, address and time; what you type filters the list
- Véu: on a page, the search bar has a star at the start to save it to the favorites and a reload button at the end; the bar is lower and has no search icon (Enter opens)
- Véu: a Home button in the bottom bar, next to Forward, goes back to the home page
- Véu: the menu opens right above the bottom bar instead of covering the whole screen
- Véu: the Instagram icon now has the size of the other shortcuts
- Véu: tapping the search bar turns the page gray and hides the bottom bar
- Véu: the menu is a grid with Favorites, History, Ad blocker, Download, Account and Settings, and a down arrow that closes it; images, JavaScript, direct connection, new identity and About moved to Settings
- Véu: in the tab manager, the "Tabs" and "Anonymous" buttons are aligned
- Véu: Desktop (shows pages as on a computer) and Find in page (highlights and steps through the text you look for) in the menu
- Véu: the menu has rounder corners, its icons sit in black circles and their names are centered below them
- Véu: the shortcut icons of the home page all have the same size, the ones you add too
- Véu: in the tab manager, "Anônimas" is now "Anônimo"
- Véu: tapping the search bar turns the whole screen gray
- Véu: History looks like the suggestions of the search bar, split by day, and the Clear history button stays at the bottom, centered
- Véu: swipe a suggestion or a visit in the history to either side to delete it (a red background shows)
- Updates: only the apps that changed get a new version; before, every system version updated all the apps
- Véu: the gray background of the search bar and of the History is darker, so it no longer looks white; the bottom bar of the menu is white
- Véu: in the menu, Desktop and Find in page turn green when on, and gray on the home page (they only work on a page)
- Véu: Settings are split into categories: General, Privacy and security, Ad blocker, Tor network and Downloads
- Véu: fingerprint (or the device's screen lock) to open Véu, or only for the anonymous tabs
- Véu: ad blocker with on/off, allow ads on a site, see what was blocked on the page, your own list of blocked domains and hide cookie notices; the menu button opens these options
- Véu: Tor network with the connection status, exit country, bridges (address:port) and Reconnect; Shield OS itself builds and checks the Tor configuration
- Véu: open pages in desktop mode, always load images, clear history on close and save files without asking
- Véu: Settings are now menus by category (General, Home page, Search, Tabs, Privacy and security, Ad blocker, Tor network and Downloads); each one opens its screen
- Véu: the search bar only shows on the home page and on sites; the other screens have Back and their name at the top
- Véu: Search lets you choose the engine (DuckDuckGo, Startpage, Mojeek or Brave Search) and turn the suggestions off; Home page can hide Véu's shortcuts; Tabs closes them all and can close the anonymous ones with the last normal tab
- Véu: in the menu, a tap on Ad blocker turns it on and off (green when on); its options are in Settings > Ad blocker
- Véu: block ads that open another tab (links and scripts that lead to ads, and windows the page opens)
- Véu: at the top of the Ad blocker, a chart of what was blocked in the last 7 days, the totals and the sites with the most blocked (anonymous tabs are not counted)
- Véu: on the home page, Desktop and Find in page show their icon almost gone
- Python: the python (and python3) command in the Terminal with spi install python: a Python 3 written from scratch, with classes, exceptions, f-strings, files, input() and the modules math, random, time, sys, os, json, string, functools and itertools (man python)
- Véu: the bottom bar is gray again, the menu has a white background, and Desktop and Find in page turn a darker gray with an almost invisible icon where they cannot be used
- Véu: touch and hold the Ad blocker in the menu to open its options
- Véu: the browser itself picks the colors of the bars, the menu and the circles; later changes to its look come with the Véu update alone

## build-127
### pt
- Véu: tela inicial toda branca, sem a barra de título: no topo fica só a barra de pesquisa, com cantos arredondados, e embaixo dela só aparece um aviso quando há risco (conexão direta ou página sem criptografia)
- Véu: os atalhos para Instagram, Facebook e DuckDuckGo mostram o ícone de cada site, e os até quatro atalhos seus (botão +) buscam o ícone do site pelo Tor ao salvar
- Véu: o menu (favoritos, histórico, recarregar e as chaves de privacidade) é uma lista compacta com um ícone para cada opção, e o botão de três pontos do gerenciador de abas fica no topo e abre um menu pequeno logo abaixo dele
- Véu: barra inferior com Voltar, Avançar, Menu e o gerenciador de abas
- Java: javac, java e jar como os do JDK no Terminal (spi install java): compile .java em .class, rode classes e .jar com argumentos e entrada do teclado, e crie, liste e extraia .jar. O programa roda no Android Runtime, no processo isolado dos programas Java (man java)
- O Shield OS agora tem o seu próprio repositório, github.com/Gustavo1311/ShieldOS, usado pelo app como submódulo
- Véu: gerenciador de abas com prévia de cada página, X para fechar, botão + flutuante, opção Fechar todas as abas e abas anônimas (sempre pelo Tor, sem histórico)
- Véu: favoritos e histórico ficam salvos neste aparelho; Nova identidade apaga o histórico
- Véu: cantos arredondados (border-radius) e cores light-dark() nas páginas
- O Véu e o Shield GL (sxinfo, sxdemo, sxglgears) agora vêm nos seus pacotes, assinados: as próximas versões deles chegam pela Central de Atualizações, sem precisar de um app novo
- O app passa a cuidar só do núcleo (sistema, aparelho e o desenho das telas); as telas dos programas, os ícones e o gerenciador de abas vêm dos pacotes
### en
- Véu: an all-white home screen without the title bar: at the top there is only the search bar, with rounded corners, and under it a warning only shows up when there is a risk (direct connection or a page that is not encrypted)
- Véu: the shortcuts to Instagram, Facebook and DuckDuckGo show the icon of each site, and up to four of your own (+ button) fetch the icon of the site through Tor when saved
- Véu: the menu (favorites, history, reload and the privacy switches) is a compact list with an icon for each option, and the three dots button of the tab manager sits at the top and opens a small menu right below it
- Véu: bottom bar with Back, Forward, Menu and the tab manager
- Java: javac, java and jar like the ones of the JDK in the Terminal (spi install java): compile .java into .class, run classes and .jar files with arguments and keyboard input, and create, list and extract .jar files. The program runs on the Android Runtime, in the isolated process of Java programs (man java)
- Shield OS now has its own repository, github.com/Gustavo1311/ShieldOS, used by the app as a submodule
- Véu: tab manager with a preview of each page, X to close, a floating + button, a Close all tabs option and anonymous tabs (always through Tor, no history)
- Véu: favorites and history are kept on this device; New identity erases the history
- Véu: rounded corners (border-radius) and light-dark() colors in pages
- Véu and Shield GL (sxinfo, sxdemo, sxglgears) now come in their own signed packages: their next versions arrive through the Update Center, with no new app
- The app now only takes care of the core (system, device and drawing screens); the screens of programs, their icons and the tab manager come from the packages

## build-115
### pt
- Pen drives e HDs: o Shield OS fala direto com o dispositivo pelo USB, sem o Android, e grava a tabela de partições (GPT ou MBR) e formata em FAT32
- App Discos: toque num pen drive para criar tabela, criar, formatar, renomear e apagar partições, e ejetar
- Terminal: sudo disk attach sda, fdisk, parted e mkfs.fat funcionam em /dev/sda; sudo disk eject sda devolve ao Android
- Voltar no Arquivos aberto pelo Cofre ou pelo Discos volta para o app de onde você veio
- Leitor de FAT32 e FAT16 do próprio Shield OS: monte a partição do pen drive no Discos (ou sudo mount /dev/sda1 /mnt/pen) e abra, copie, renomeie e apague arquivos, com nomes longos e acentos
- Novo Shield GL, gráficos 3D feitos do zero e inspirados no Mesa 3D: apps Demos 3D e Engrenagens, e os comandos sxinfo, sxglgears e sxdemo
- Terminal: o ls usa colunas do tamanho de cada nome, sem espaço sobrando entre Download e Mídia
- O app Programas saiu: instale, desinstale e veja os programas em Configurações > Aplicativos
- Novo navegador Véu, feito do zero em C e C++: Tor por padrão, nada salvo no disco, cookies separados por site, rastreadores e imagens bloqueados (toque para carregar) e JavaScript desligado, ligável por site
- Terminal: sxweb abre o Véu, e sxweb endereço mostra a página como texto com os links numerados
### en
- Pen drives and HDs: Shield OS talks to the device directly over USB, without Android, and writes the partition table (GPT or MBR) and formats as FAT32
- Disks app: tap a pen drive to make a table, create, format, rename and delete partitions, and eject
- Terminal: sudo disk attach sda, fdisk, parted and mkfs.fat work on /dev/sda; sudo disk eject sda gives it back to Android
- Back in Files opened from the Vault or Disks returns to the app you came from
- Shield OS's own FAT32 and FAT16 reader: mount the pen drive partition in Disks (or sudo mount /dev/sda1 /mnt/pen) and open, copy, rename and delete files, with long names and accents
- New Shield GL, 3D graphics made from scratch and inspired by Mesa 3D: the 3D Demos and Gears apps, and the sxinfo, sxglgears and sxdemo commands
- Terminal: ls uses columns as wide as each name, with no extra space between Download and Mídia
- The Programs app is gone: install, uninstall and see programs in Settings > Apps
- New Véu browser, made from scratch in C and C++: Tor by default, nothing saved to disk, cookies kept apart per site, trackers and pictures blocked (tap to load) and JavaScript off, can be turned on per site
- Terminal: sxweb opens Véu, and sxweb address shows the page as text with numbered links

## build-105
### pt
- Novo app Email: contas Gmail, Yahoo, iCloud e outros provedores (IMAP e SMTP), com anexos, rascunhos, busca e avisos de email novo
- Email local entre as contas deste aparelho (nome@shield), também pelo comando mail no Terminal
- Novo app Discos: discos virtuais com tabelas GPT e MBR, partições ext4 e FAT32, formatar, redimensionar e montar
- Comandos de disco no Terminal: disk, lsblk, fdisk, parted, mkfs, blkid e fsck
- Partições montadas aparecem em Arquivos
- Aviso ao conectar e remover qualquer dispositivo USB, e ícone USB na barra de status
- Configurações > Aparência: tamanho do texto, de Pequeno a Enorme
- Captura de tela com clarão, som e miniatura que abre na Galeria
- Ao iniciar, uma mensagem mostra as novidades quando há atualização
- Programas saiu do menu de aplicativos e fica em Configurações
- Ícones do menu de aplicativos alinhados, com nomes de uma ou duas linhas
### en
- New Email app: Gmail, Yahoo, iCloud and other providers (IMAP and SMTP), with attachments, drafts, search and new mail notices
- Local email between the accounts of this device (name@shield), also with the mail command in the Terminal
- New Disks app: virtual disks with GPT and MBR tables, ext4 and FAT32 partitions, format, resize and mount
- Disk commands in the Terminal: disk, lsblk, fdisk, parted, mkfs, blkid and fsck
- Mounted partitions show up in Files
- Notice when any USB device is plugged in or removed, and a USB icon in the status bar
- Settings > Appearance: text size, from Small to Huge
- Screenshot with a flash, a sound and a thumbnail that opens in Gallery
- At start, a message shows what is new when there is an update
- Software left the app menu and is in Settings
- App menu icons aligned, with names of one or two lines
