# Shield App + Shield OS

**Shield App** é um aplicativo Android que roda o **Shield OS**, um sistema operacional escrito do zero em **C, C++ e Java**, com foco em **privacidade e segurança**.

O Shield OS vem **pré-instalado num arquivo zip** (`shieldos.zip`). O zip não vai dentro do APK: na primeira abertura o app o baixa da página de **Releases** deste repositório e confere o SHA-256 gravado no APK, recusando qualquer arquivo diferente. Ele tem uma árvore de arquivos no estilo Linux e usa o hardware do Android através de uma camada de abstração (HAL). Os pacotes usam o formato próprio **`.spi`** (Shield Package Installer).

## Como funciona

O Android não permite que um app dê boot num kernel próprio direto no hardware. O Shield OS é então um **SO em espaço de usuário**: um núcleo próprio (`shieldk`) roda dentro do app e oferece processos, sistema de arquivos, usuários e permissões. O hardware chega por pontes JNI.

```
┌──────────────────────── Shield App (Java) ────────────────────────┐
│ Interface gráfica (ui/) · Terminal · RootfsInstaller               │
│ HAL: bateria, sensores, GPS, vibração, rede, Keystore, entropia    │
└──────────────────────────────┬─────────────────────────────────────┘
                               │ JNI (libshieldos.so)
┌──────────────────────── Userland (C++) ────────────────────────────┐
│ init · login · shsh (shell) · 70+ comandos · spi · vault · fw · edit │
└──────────────────────────────┬─────────────────────────────────────┘
                               │ chamadas de sistema (sys_*)
┌──────────────────────── Núcleo shieldk (C) ────────────────────────┐
│ VFS + jaula · rootfs · tmpfs · procfs · devfs · sysfs · processos  │
│ pipes · TTY · usuários · permissões · auditoria · firewall · cripto │
└────────────────────────────────────────────────────────────────────┘
```

## Estrutura do projeto

| Caminho | Conteúdo |
|---|---|
| `app/src/main/cpp/kernel/` | Núcleo em C: VFS, processos, console, permissões, segurança, boot |
| `app/src/main/cpp/kernel/crypto/` | SHA-256/512, HMAC, PBKDF2, ChaCha20-Poly1305 e Ed25519, escritos do zero |
| `app/src/main/cpp/userland/` | Userland em C++: shell, comandos, `spi`, cofre, editor |
| `app/src/main/cpp/jni/` | Ponte JNI e implementação Android da HAL |
| `app/src/main/java/com/shield/app/` | App Android: terminal, instalador, HAL Java, Keystore |
| `rootfs/` | Árvore base do Shield OS (`/etc`, `/boot`, serviços) |
| `packages/` | Fontes dos pacotes `.spi` que já vêm no sistema |
| `tools/` | `mkrootfs` (gera o zip) e `spi-build` (cria pacotes no PC) |
| `host/` | Versão do Shield OS para terminal Linux e testes automáticos |

## Compilar

### Pelo GitHub Actions (recomendado)

1. Crie um repositório no GitHub e envie o projeto:
   ```bash
   git remote add origin https://github.com/SEU_USUARIO/ShieldApp.git
   git push -u origin main
   ```
2. O workflow `.github/workflows/build.yml` roda os testes do núcleo e compila o APK.
3. Cada build no `main` cria uma **Release** (`build-N`) com o `ShieldApp-build-N.apk` e o `shieldos.zip`. Instale o APK: ele baixa o zip daquela mesma Release.

### No Android Studio

Abra a pasta do projeto. A tarefa `packRootfs` gera o `shieldos.zip` em `app/build/rootfs/` e grava a URL e o SHA-256 no APK. O computador precisa ter `cmake` e um compilador C/C++. Para um build local funcionar, publique esse zip numa Release e passe `-ProotfsTag=<tag>` (e `-ProotfsRepo=usuario/repo`, se for outro repositório).

### Testes e versão de terminal (Linux)

```bash
cmake -S host -B build/host && cmake --build build/host -j
ctest --test-dir build/host --output-on-failure
tools/build_rootfs.sh build/shieldos.zip
./build/host/shieldos-host --zip build/shieldos.zip --data shield-data
```

## Usando o Shield OS

O app abre numa interface gráfica para celular inspirada no GNOME. Na primeira vez, ele pergunta o idioma (português ou inglês), baixa o sistema e pede conta, aparência e opções de privacidade.

- **Tela inicial:** relógio e barra de aplicativos. O botão Voltar leva para onde o aplicativo foi aberto: o menu, a tela inicial ou outro aplicativo.
- **Menu de aplicativos:** o último botão da barra abre todos os aplicativos e a busca.
- **Ícones e barra:** segure um aplicativo no menu e arraste para a tela inicial ou para a barra. Arraste de novo para reorganizar ou soltar em Remover. A barra só aparece na tela inicial.
- **Voltar do menu:** puxe a lista de aplicativos para baixo.
- **Contas:** em Configurações > Contas. A administradora instala, remove e muda o sistema com a senha. A comum só usa os aplicativos e os próprios arquivos.
- **Digital e rosto:** em Configurações > Conta. Usa o que já está cadastrado no celular (Android 9+ para digital, 11+ para rosto).
- **Janelas abertas:** toque ou deslize a linha fina no fim da tela. Arraste um cartão para cima para fechar o app.
- **Configurações rápidas:** toque na barra superior.
- **Bloqueio:** acontece quando a tela apaga.
- **Arquivos:** separa Download, Mídia e Documentos, extrai `.zip`, `.tar` e `.tar.gz` e compacta em `.zip`.
- **Instalador:** abrir um `.spi` mostra o que ele pede e pergunta a pasta de instalação.
- **Galeria:** fotos e vídeos do Shield OS em álbuns, que são pastas dentro de `Midia`. Importa do celular e salva cópias nele.
- **Câmera:** fotos e vídeos com flash, zoom, foco por toque, temporizador e grade. A localização nunca é gravada.
- **Vídeo e Música:** a música continua com a tela apagada.
- **Aplicativos:** Arquivos, Terminal, Editor de Texto, Cofre, Monitor, Calculadora, Galeria, Câmera, Vídeo e Música são pacotes `.spi` (`packages/app-*`), que dá para remover e reinstalar em Programas. Os atalhos ficam em `/usr/share/applications` e o código em `/usr/lib/apps`. Programas, Configurações e o Instalador ficam no APK.

Aplicativos com janela só abrem se forem assinados com a chave do projeto, cuja parte pública fica gravada no APK.

A interface roda com a identidade de quem fez login. Ações administrativas pedem a senha, como o `sudo`.

No Terminal, `help` lista os comandos e `man security` resume o modelo de segurança. `extract` e `zip` cuidam de arquivos compactados, e `locale pt` ou `locale en` troca o idioma.

## Chaves de assinatura

Rode `tools/create_signing_key.sh` antes da primeira Release. Ele cria a chave do APK e a dos pacotes. Sem a chave fixa do APK, cada build tem outra assinatura, e o Android exige desinstalar o app (perdendo os dados) para atualizar.

## Formato `.spi`

```
"SPI1" | versão | flags | manifesto (chave=valor) | payload (arquivo SAR)
       | SHA-256 de tudo | chave pública Ed25519 | assinatura Ed25519
```

Exemplo de manifesto:

```ini
name=meu-app
version=1.0.0
description=Meu aplicativo
depends=shield-utils
permissions=net,sensors
relocatable=yes
postinstall=usr/lib/meu-app/postinstall
```

Para criar um pacote dentro do Shield OS:

```bash
spi keygen
sudo spi trust ~/.spi/signing.pub
spi build meu-app
sudo spi install meu-app-1.0.0.spi
```

Com `relocatable=yes`, o pacote pode ir para outra pasta: `sudo spi install --prefix /opt/meu-app meu-app-1.0.0.spi`. Os scripts dele não podem depender de caminhos fixos em `/usr`.

No PC, use `build/tools/spi-build`.

O instalador verifica:
- **Integridade:** o hash SHA-256 do pacote.
- **Assinatura:** a assinatura Ed25519, feita por uma chave confiável em `/etc/spi/trusted.d`.
- **Dependências:** todas precisam estar instaladas.
- **Caminhos:** o pacote só traz arquivos para `/usr`, `/opt`, `/etc` e `/var/lib`, sem tocar em arquivos protegidos. A parte `/usr` pode ir para a pasta que você escolher.
- **Conflitos:** nenhum arquivo do sistema ou de outro pacote é sobrescrito.

Depois de instalado, um programa de pacote que tenha sido modificado não é executado.

## Segurança e privacidade

- **Núcleo:**
  - Jaula de caminhos e permissões Unix (dono, grupo, rwx, sticky bit) checadas em toda chamada.
  - Senhas com PBKDF2-SHA256 de 100 mil iterações e atraso contra força bruta.
  - Conta root bloqueada e uso de `sudo` restrito ao grupo `wheel` (contas administradoras).
  - Biometria ligada a uma chave do Android Keystore. O sistema guarda só o SHA-256 de um código aleatório, e o Cofre continua pedindo a senha.
- **Auditoria:** `/var/log/audit.log` é escrito só pelo núcleo. Nem o root consegue alterar ou apagar o log.
- **Cofre:** usa ChaCha20-Poly1305. A chave combina a sua senha com um segredo guardado no **Android Keystore**, então o cofre não abre em outro aparelho. Aberto, o conteúdo fica só na RAM. Ele é trancado ao sair da sessão e ao desligar.
- **Download inicial:** é a única conexão feita pelo próprio app, só por HTTPS e só para o GitHub.
- **Rede:** o firewall de saída bloqueia tudo por padrão e só aceita HTTPS. O app não confia em certificados instalados pelo usuário.
- **Hardware:**
  - Os interruptores de privacidade valem para todos os programas.
  - Pacotes só usam rede, sensores, GPS ou vibração com permissão explícita (`perms`).
- **App:**
  - `FLAG_SECURE` bloqueia prints e a miniatura em "recentes".
  - Não há backup na nuvem.
  - O teclado roda sem sugestões e sem aprendizado.
  - O histórico do shell nunca vai para o disco.
- **Integridade:** o zip baixado precisa ter o tamanho e o SHA-256 gravados no APK. Depois o instalador confere cada arquivo contra `/boot/SHA256SUMS`, e `spi verify` confere os pacotes instalados.

## Limitações conhecidas

- O Shield OS roda dentro do app. Ele não substitui o Android nem dá boot no hardware, e o kernel Linux do Android continua por baixo.
- Os programas nativos ficam embutidos na `libshieldos.so`. O Android 10+ proíbe executar binários baixados (regra W^X), então os pacotes `.spi` trazem scripts do shell, configurações e dados.
- O shell é próprio e mais simples que o bash. Ele tem `if`, `while`, `for`, pipes, redirecionamentos, `$(...)` e `$((...))`, mas não tem funções nem `case`.
- Sensores, GPS e vibração só funcionam no aparelho. Na versão de terminal eles aparecem como indisponíveis.
