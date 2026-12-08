# Novidades

A seção mais nova fica no topo. Ao gerar uma versão, o CI usa a primeira seção como texto da Release
(o título "Nova versão" vira "build-N"), e o sistema mostra esses itens ao avisar que há atualização.

## Nova versão
### pt
- Pen drives e HDs: o Shield OS fala direto com o dispositivo pelo USB, sem o Android, e grava a tabela de partições (GPT ou MBR) e formata em FAT32
- App Discos: toque num pen drive para criar tabela, criar, formatar, renomear e apagar partições, e ejetar
- Terminal: sudo disk attach sda, fdisk, parted e mkfs.fat funcionam em /dev/sda; sudo disk eject sda devolve ao Android
- Voltar no Arquivos aberto pelo Cofre ou pelo Discos volta para o app de onde você veio
### en
- Pen drives and HDs: Shield OS talks to the device directly over USB, without Android, and writes the partition table (GPT or MBR) and formats as FAT32
- Disks app: tap a pen drive to make a table, create, format, rename and delete partitions, and eject
- Terminal: sudo disk attach sda, fdisk, parted and mkfs.fat work on /dev/sda; sudo disk eject sda gives it back to Android
- Back in Files opened from the Vault or Disks returns to the app you came from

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
