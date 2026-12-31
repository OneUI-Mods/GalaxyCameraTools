# Galaxy Camera Tools

[日本語](../README.md) · [English](../README.en.md) · [한국어](README.ko.md) · [简体中文](README.zh-CN.md) · [繁體中文](README.zh-TW.md) · [Русский](README.ru.md) · [Português (Brasil)](README.pt-BR.md) · [Bahasa Indonesia](README.id.md) · [Türkçe](README.tr.md) · [Español](README.es.md)

Galaxy Camera Tools é um módulo experimental do Vector que amplia os recursos da Câmera Samsung, Samsung Capture, Camera Assistant e Expert RAW. Cada recurso pode ser ativado ou desativado individualmente, e as configurações permanecem sincronizadas entre o aplicativo Galaxy Camera Tools e o Camera Assistant.

Os APKs de lançamento assinados mais recentes estão disponíveis no [OneUI Mods Manager](https://github.com/OneUI-Mods/OneUIModsManager) ou em [GitHub Releases](https://github.com/OneUI-Mods/GalaxyCameraTools/releases).

## Requisitos

É necessário um dispositivo Samsung Galaxy ARM de 64 bits (`arm64-v8a`), Android 15 (API 35) ou superior, ambiente root compatível e Vector com suporte à libxposed API 102. O aplicativo tem como alvo o Android 17 (API 37).

- **Android 15 / One UI 7 e Android 16 / One UI 8**: oferecem suporte à otimização de inicialização e ao controle nativo do som do obturador em compilações compatíveis da Câmera Samsung, além de suprimir sons forçados do Samsung Capture ao gravar ou capturar a tela da câmera.
- **Android 17 / One UI 9**: adiciona recursos para foto e vídeo, Expert RAW, Camera Assistant, lanterna pelo Painel Rápido e lentes Camera2 adicionais em aplicativos de terceiros.

## Recursos

| Recurso | Comportamento |
| --- | --- |
| Otimização de inicialização da Câmera Samsung | Ignora registros desnecessários de BroadcastReceiver na inicialização |
| Som do obturador | Exibe a opção nativa de som do obturador nas configurações da câmera e remove a reprodução forçada em compilações compatíveis. No Android 15–17, também suprime sons forçados no Samsung Capture (`com.samsung.android.app.smartcapture`) |
| Prévia de fotos em 60 fps | Continua solicitando 60 fps ao dar zoom em prévias compatíveis, inclusive sob avisos térmicos leves, voltando à taxa padrão em temperaturas altas |
| Prévia de fotos mais leve | Reduz a resolução da prévia de fotos traseiras compatíveis mantendo intacta a resolução da foto salva |
| Exibir lente ativa | Exibe na parte superior da prévia qual lente física está em uso com visual integrado à UI nativa, adaptado para retrato e paisagem |
| Troca suave de lentes na Câmera Samsung | Zoom logarítmico contínuo na prévia ao vivo em Foto e Vídeo, compatível com Super Estabilização e trava de horizonte |
| Nunca usar teleobjetiva 3× | Requer o módulo HAL complementar para KernelSU, APatch ou Magisk (instalação e atualização automática pelo app). Em 3× usa recorte da grande-angular; a 5× continua disponível. Desativado, o HAL permanece 100% original |
| Modo Macro | Adiciona modo Macro nativo à Câmera Samsung (requer HAL complementar v0.2.45 ou posterior), fixo na ultrawide 0.6× com autofoco a laser e zoom até 15× com atalhos 0.6 / 1 / 2 / 3 / 5 / 10 / 15× |
| 120 fps em vídeo normal | Adiciona opções traseiras FHD e UHD 120 fps compatíveis ao modo Vídeo padrão |
| Lanterna/flash na ultrawide | Permite usar flash e luz de vídeo nativos na lente ultrawide traseira |
| Trava de foco durante o flash | Mantém a posição de foco pré-flash e restaura o AF após a captura ou cancelamento |
| Lanterna no Painel Rápido | Permite controlar a lanterna durante o uso da câmera traseira em foto ou vídeo normal |
| Troca de lentes no Expert RAW | Transição suave com zoom e fade para a nova lente |
| Camera2 em apps de terceiros | Permite selecionar lentes traseiras adicionais em aplicativos de câmera compatíveis |

## Instalação e uso

1. Instale o APK assinado pelo [OneUI Mods Manager](https://github.com/OneUI-Mods/OneUIModsManager) ou [GitHub Releases](https://github.com/OneUI-Mods/GalaxyCameraTools/releases).
2. Ative o Galaxy Camera Tools no Vector e selecione os escopos na tabela abaixo conforme os recursos desejados.
3. Após instalar ou atualizar o APK, force a parada e reabra os aplicativos afetados. Se incluiu SystemUI, recarregue-o também (você pode usar o [Galaxy Reload](https://github.com/OneUI-Mods/galaxy-reload)).
4. Ative os recursos desejados no Galaxy Camera Tools ou no Camera Assistant. Na instalação inicial, todas as opções de câmera vêm desativadas.

| Recursos | Escopo no Vector |
| --- | --- |
| Otimização de inicialização, som do obturador, foto, vídeo, lente ativa, pular 3×, modo Macro, luz ultrawide, trava de foco | Câmera Samsung |
| Supressão de sons forçados em gravações e capturas de tela da câmera | Samsung Capture (`com.samsung.android.app.smartcapture`) |
| Opções extras no Camera Assistant | Camera Assistant |
| Transições de lentes RAW | Expert RAW |
| Lanterna no Painel Rápido | Câmera Samsung e SystemUI |
| Lentes adicionais em apps de terceiros | Selecione cada app de câmera desejado |

### Usar o recurso de pular a teleobjetiva 3× e o modo Macro

Os ajustes aparecem quando a Camera2 detecta uma grande-angular e uma teleobjetiva de cerca de 3× na mesma câmera traseira. O modo Macro também exige uma ultra-angular. As bibliotecas CamX SAT e MCX são verificadas na instalação e na inicialização. Os patches atuais exigem quatro câmeras com duas teleobjetivas. HALs incompatíveis mantêm o funcionamento original.

1. No topo da aba **Câmera**, toque em instalar (ou atualizar) no cartão do **módulo HAL complementar** e conceda acesso root. Também é possível instalar o ZIP avulso via KernelSU, APatch ou Magisk.
2. Faça uma **reinicialização normal** após a primeira instalação e após cada atualização do módulo complementar. Depois de ativo, reinicializações suaves também são suportadas.
3. Quando o cartão indicar ativo, habilite **Nunca usar teleobjetiva 3×** ou **Modo Macro** e reabra a Câmera Samsung.

O aplicativo atualiza o módulo complementar automaticamente ao ser aberto quando há uma versão mais nova incluída. O modo Macro requer o módulo complementar v0.2.45 ou superior e reinicialização normal.

### Interface, temas e configurações

No Android 17 há quatro abas (**Câmera**, **Expert RAW**, **Camera2** e **Status e informações**); no Android 15 e 16 apenas Câmera e Status e informações. O app utiliza Material 3 (claro/escuro) com suporte a **Material You** (cores dinâmicas do papel de parede).

- Para o **som do obturador**, habilite o desbloqueio na aba Câmera e depois ajuste a opção nativa nas configurações da Câmera Samsung.
- A **troca suave de lentes** é configurada separadamente na Câmera e no Expert RAW e funciona mesmo com a prévia de 60 fps desativada.
- As **lentes Camera2 adicionais** exigem permissão de câmera e um seletor de lentes no aplicativo alvo.
- Os hooks dependentes de configurações ou cache aguardam o **primeiro desbloqueio após a inicialização**, usando notificação do sistema sem polling nem serviços residentes extras.

## Idiomas suportados

O aplicativo oferece suporte completo aos 10 idiomas abaixo. No Android 13 e superior, você também pode escolher o idioma individualmente nas configurações do sistema (**Configurações → Aplicativos → Galaxy Camera Tools → Idioma**).

- Inglês (`en`)
- Japonês (`ja`)
- Coreano (`ko`)
- Chinês simplificado (`zh-CN`)
- Chinês tradicional (`zh-TW`)
- Russo (`ru`)
- Português (Brasil) (`pt-BR`)
- Indonésio (`id`)
- Turco (`tr`)
- Espanhol (`es`)

## Compatibilidade após atualizações

Após atualizar um aplicativo alvo, abra o Galaxy Camera Tools primeiro para concluir a preparação e depois reabra o aplicativo alvo. O módulo usa DexKit 2.3.1 para localizar classes, métodos e campos dinamicamente sem depender de listas fixas de builds, salvando resultados em cache por geração. Recursos cujo alvo não puder ser identificado com segurança permanecem inativos.

## Limitações e verificações

- 120 fps cobre apenas configurações traseiras FHD/UHD 16:9 compatíveis (não inclui 8K, HD, câmera frontal ou proporções incomuns).
- 60 fps na prévia depende de resolução, iluminação, temperatura e processamento; as proteções térmicas da Samsung permanecem ativas.
- **Prévia de fotos mais leve** reduz apenas a resolução da prévia, mantendo intacta a foto salva.
- A lanterna do Painel Rápido é desligada automaticamente ao sair da câmera, preservando as proteções térmicas e de bateria.
- Antes de gravações importantes, faça um teste curto para verificar vídeo, áudio e os recursos necessários.

## Desativação e recuperação

Desative o recurso e reabra o aplicativo alvo para interrompê-lo, ou desative o módulo no Vector e recarregue os processos alvo.

A proteção contra travamentos (**CrashGuard**) suspende modificações em um aplicativo após três falhas confirmadas em dois minutos após operações do módulo (reinicializações normais e ANRs em segundo plano são ignorados). A proteção é redefinida automaticamente ao atualizar o módulo ou o aplicativo alvo, ou manualmente em **Status e informações**.

## Desenvolvimento e licenças

O APK de lançamento inclui apenas `arm64-v8a` e os 10 idiomas listados, utiliza R8 para reduzir código e recursos, exclui metadados desnecessários e usa assinatura V2/V3. O módulo desanexa-se imediatamente de processos auxiliares fora do escopo.

Consulte o [guia de desenvolvimento](development.md) e o [ambiente de compilação](build-environment.md). Relate problemas em [Issues](https://github.com/OneUI-Mods/GalaxyCameraTools/issues) informando modelo do aparelho, versões do sistema/aplicativo e passos para reproduzir.

Distribuído sob a [MIT License](../LICENSE). Acesse **Licenças de código aberto** em Status e informações para pesquisar e copiar licenças em tela cheia. Nenhum binário, imagem ou código da Samsung é incluído.

[Catálogo de aplicativos OneUI Mods](https://github.com/OneUI-Mods)

## Apoie o desenvolvimento

Se este projeto é útil para você, considere apoiar meu trabalho pelo [GitHub Sponsors](https://github.com/sponsors/ryuya0124).

[![Apoie o desenvolvimento](https://img.shields.io/badge/Sponsor-EA4AAA?style=for-the-badge&logo=githubsponsors&logoColor=white)](https://github.com/sponsors/ryuya0124)
