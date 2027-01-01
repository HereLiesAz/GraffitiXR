# Política de privacidade do GraffitiXR

**Última atualização:** 2026-12-30

**Em vigor:** 2026-12-30

HereLiesAZ criou o GraffitiXR. É gratuito e o código-fonte está disponível para consulta (source-available). Esta página diz o que o app faz com suas informações.

## Resumo

*   Sem conta, sem anúncios, sem análise própria e sem servidor nosso.
*   Não recebemos suas imagens, projetos nem localização, a não ser que você mesmo os envie.
*   Alguns recursos enviam dados ao Google, ao GitHub, ao Hugging Face, a outro telefone ou a um app que você escolher. Todos estão listados abaixo.

## O que fica no seu telefone

Seus projetos e configurações ficam no armazenamento privado do app. Você adiciona imagens com o seletor de fotos ou arquivos do Android, ou compartilhando-as com o app; o seletor entrega só o que você escolhe. Uma imagem usada como desenho ou fundo é salva como imagem nova, sem os dados ocultos (como GPS) do arquivo original. A remoção de fundo roda no telefone, com um modelo que faz parte do app. Um desenho grande é também guardado no tamanho completo, para mostrar os detalhes quando o telefone está parado; os dados ocultos também são removidos.

## Permissões

*   **Câmera:** para as visões de RA e sobreposição, capturar sua parede e ler um código do Link.
*   **Localização (opcional):** veja abaixo.
*   **Armazenamento:** só no Android 9 ou anterior, pedida quando você salva uma imagem ou timelapse na galeria.
*   **Internet e estado da rede:** para os recursos abaixo que usam rede.

## Localização e direção

O app pede a localização quando você começa a capturar seu Doodle em RA. Funciona sem ela. Se permitir, o projeto registra onde a captura foi feita (latitude, longitude, altitude e precisão). O Android obtém isso pelo Google Play Services.

O projeto também registra como o telefone estava sendo segurado, incluindo a direção da bússola.

**Compartilhar projeto** e o Link removem toda localização da cópia enviada. A direção da bússola e os ângulos do telefone permanecem.

## Google Play Services para RA (ARCore)

Este aplicativo usa o [Google Play Services para RA (ARCore)](https://play.google.com/store/apps/details?id=com.google.ar.core), fornecido pela Google LLC e regido pela [Política de Privacidade do Google](https://policies.google.com/privacy).

O modo RA usa o ARCore nos telefones compatíveis. O ARCore processa imagens da câmera e dados dos sensores de movimento para acompanhar o telefone. O Google informa que ele também coleta:

*   o identificador da sua conta do Google, se você estiver conectado, ou um identificador do aparelho, se não;
*   dados de desempenho e diagnóstico sobre o app, o ARCore e o telefone;
*   quais funções do ARCore o app usa.

O Google informa que usa esses dados para medir uso e desempenho e melhorar a RA, que não os compartilha com terceiros e que os criptografa em trânsito. Veja [o que o ARCore coleta](https://developers.google.com/ar/develop/play-safety-label) e [como o Google trata os dados](https://support.google.com/ar?p=how-google-play-services-for-ar-handles-your-data).

## Cloud Anchors (só se você permitir)

Cloud Anchors recoloca as bordas da sua parede numa visita posterior. O app pergunta na primeira vez que você marca as bordas de uma parede. Até você permitir, nada é enviado para isso.

Para viabilizar esta sessão, o Google processará dados de sensores (por exemplo, câmera e localização). [Saiba mais](https://support.google.com/ar?p=how-google-play-services-for-ar-handles-your-data).

*   **O que é enviado:** dados visuais da parede pela câmera, com a posição do telefone em relação a ela, ao criar a âncora e de novo quando o app a procura.
*   **Por quanto tempo:** o Google informa que os dados visuais enviados para criar uma âncora são apagados em até 24 horas. O Google mantém a âncora construída a partir deles. O app pede 1 dia.
*   **O ID da âncora** fica salvo no projeto e vai nas cópias que você compartilha.
*   **Desativar:** Configurações → Privacidade → Cloud Anchors. Interrompe o uso futuro. Não apaga âncoras já criadas, e apagar um projeto também não; o app não tem um botão para isso.
*   **Ao ar livre:** se você também permitiu a localização precisa e o telefone tiver suporte, o app ativa o serviço Geospatial e a geometria de edifícios do ARCore. O Google processa sua localização precisa e o que a câmera vê para determinar onde a parede fica na Terra, e informa que pode manter a localização de forma anonimizada para melhorar seus serviços. Essa posição é salva no projeto; as cópias que você compartilha ou envia pelo Link não a incluem. Desativar os Cloud Anchors desativa isso também.

## Link (dois telefones)

O Link conecta dois telefones diretamente pelo mesmo Wi-Fi ou ponto de acesso. A conexão é criptografada e nada passa por servidor. O anfitrião mostra um QR code; quem o ler pode entrar, então mostre só a pessoas de confiança.

*   O anfitrião envia o projeto (sem localização), seu Doodle e as alterações, e imagens da sua câmera se o outro telefone pedir para vê-la.
*   O outro telefone envia suas alterações. Também envia imagens da câmera para o anfitrião acompanhar melhor; isso vem ativado. Desative nesse telefone em Configurações (**Link: usar também a câmera deste telefone**).
*   O outro telefone pode ficar com uma cópia do projeto.

## Compartilhamento e outros apps

Nada disso acontece se você não fizer.

*   **Compartilhar projeto** cria um arquivo com suas imagens, Doodle, configurações, direção da bússola e o ID da âncora, se houver, sem localização. Você escolhe o destino.
*   Imagens exportadas e vídeos timelapse são salvos na galeria, onde outros apps que você autorizar podem vê-los.
*   A ferramenta **Estêncil** pode enviar seu desenho ao app separado Stencil Artist. Stencil Artist e Graffux podem devolver imagens ou projetos. Esses apps têm as próprias regras de privacidade.
*   Links (como a página de versões ou de uma loja) abrem no navegador ou no app da loja.

## Relatórios de falhas

O app publicado nunca envia um relatório de falha por conta própria. Depois de uma falha, oferece **Compartilhar relatório** na próxima abertura. Nada é enviado se você não usar, e você escolhe o destino. O relatório tem data, modelo do telefone, versão do Android, versão do app, o erro e até 1.000 linhas do registro do próprio app, que podem incluir nomes de arquivos e detalhes de projetos. O app não grava sua localização no registro.

Só versões de desenvolvimento (debug) podem enviar relatórios, se o desenvolvedor ativar e informar um token do GitHub. Eles viram issues **públicas** no GitHub.

## Diagnóstico

Se você ativar **Diagnóstico e capturas automáticas**, o app salva no telefone capturas de tela (que podem mostrar a visão da câmera) e medições de rastreamento. Ali, **Copy + share report** copia o texto para a área de transferência e permite enviá-lo com esses arquivos. Inclui o modelo do telefone e a versão do Android, e nenhuma localização.

## Atualizações e downloads

*   **Verificação de atualização:** a cada abertura, o app procura uma versão mais nova. Nenhuma configuração desativa isso. Uma instalação do Google Play consulta o Google Play; as demais, o GitHub. Nada sobre seus projetos é enviado. O servidor vê seu endereço IP, como em qualquer solicitação web. Nada é instalado sem você escolher.
*   **Desenho de linhas:** se você ativar Linhas (nas versões que têm o recurso), o app pergunta antes de baixar de huggingface.co um modelo de cerca de 34 MB. A solicitação não leva nada sobre você ou seus projetos; o servidor vê seu endereço IP. O desenho é feito depois no telefone.

## Backup e telefone novo

Os dados do app ficam fora do backup na nuvem do Google. Se você mudar de telefone usando a transferência entre aparelhos do Android (Android 12 ou posterior), seus projetos, com as localizações, e as configurações são copiados.

## Retenção e exclusão

O que está no telefone fica até você apagar o projeto, limpar os dados do app ou desinstalá-lo. Isso não remove arquivos exportados para a galeria, cópias compartilhadas nem cópias em um telefone conectado. Não temos nada a apagar, além do que você nos enviar, como um relatório publicado no GitHub.

## Segurança

Nenhum meio de guardar ou enviar dados é totalmente seguro, e não podemos garantir isso.

## Crianças

O app não é voltado a menores de 13 anos e não coletamos conscientemente dados pessoais deles. Se você é pai, mãe ou responsável e acha que sua criança nos enviou dados pessoais, fale conosco e apagaremos o que tivermos.

## Alterações

Podemos atualizar esta política. As alterações são publicadas nesta página com nova data.

## Contato

Dúvidas ou sugestões: https://github.com/HereLiesAz/GraffitiXR/issues
