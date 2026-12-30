# Política de Privacidade do GraffitiXR

**Última Atualização:** 2026-12-25

A HereLiesAZ criou o aplicativo GraffitiXR como um aplicativo de código disponível (source-available) (consulte o LICENSE do repositório e docs/LICENSING.md para os termos). Este SERVIÇO é fornecido pela HereLiesAZ sem nenhum custo e destina-se a ser usado no estado em que se encontra.

Esta página é usada para informar os visitantes sobre nossas políticas com relação à coleta, uso e divulgação de Informações Pessoais, caso alguém decida usar nosso Serviço.

Se você optar por usar nosso Serviço, você concorda com a coleta e uso de informações em relação a esta política. As Informações Pessoais que coletamos são usadas para fornecer e melhorar o Serviço. Não usaremos nem compartilharemos suas informações com ninguém, exceto conforme descrito nesta Política de Privacidade.

## Coleta e Uso de Informações

Para uma melhor experiência, ao usar nosso Serviço, podemos exigir que você nos forneça certas informações de identificação pessoal, incluindo, mas não se limitando a:

*   **Dados da Câmera:** O aplicativo requer acesso à câmera do seu dispositivo para exibir a visualização de Realidade Aumentada (AR), o modo de Sobreposição e para capturar imagens para alvos do projeto. Os dados da câmera são processados localmente em seu dispositivo e não são transmitidos aos nossos servidores, a menos que você escolha explicitamente compartilhar um arquivo de projeto. No modo AR, o Google participa em dois casos: o ARCore processa os dados da câmera para rastrear o dispositivo, e os Cloud Anchors enviam ao Google dados de características visuais da sua parede (veja “Cloud Anchors” abaixo).
*   **Armazenamento / Fotos:** O aplicativo não solicita nenhuma permissão de armazenamento. As imagens que você adiciona chegam pelo seletor de fotos ou de arquivos do sistema Android, que dão ao aplicativo acesso apenas ao arquivo que você escolhe. Os projetos são salvos no armazenamento privado do aplicativo, e as imagens exportadas são salvas na galeria de fotos do seu dispositivo.
*   **Dados de Localização (Opcional):** O aplicativo só pede a permissão de localização quando você começa a capturar um alvo de AR. Se você a conceder, o registro de captura desse alvo armazena onde ele foi capturado (latitude, longitude, altitude e precisão). Ele é salvo localmente no arquivo do projeto e só sai do seu dispositivo se você mesmo compartilhar ou exportar esse arquivo de projeto. O Link (compartilhar uma sessão com um segundo dispositivo) nunca a envia: o outro dispositivo recebe o projeto sem nenhuma localização.

## Relatórios de Falha

O aplicativo publicado nunca envia um relatório de falha. Se ele travar ou se recuperar de um erro interno, um relatório é gravado em um arquivo temporário no seu dispositivo e, na próxima abertura, uma janela oferece **Compartilhar relatório**. Nada é enviado a menos que você use essa opção, e você escolhe o destino (e-mail, conversa etc.).

O relatório contém:

*   se a falha foi fatal (o aplicativo foi encerrado) ou recuperada (capturada, com o aplicativo continuando em execução);
*   a data e a hora da falha;
*   o fabricante e o modelo do seu dispositivo, e sua versão do Android;
*   o nome da versão do aplicativo;
*   o stack trace da exceção; e
*   até as últimas 1.000 linhas da saída do logcat do próprio aplicativo (limitada ao processo deste aplicativo — não a logs de todo o sistema).

Somente versões de desenvolvimento (debug) têm, além disso, um envio opcional em **Configurações > Relatórios de falhas** (desativado por padrão, e exige um token do GitHub inserido por você). Quando ativado, o relatório é registrado como uma **issue pública** em github.com/HereLiesAz/GraffitiXR, visível para qualquer pessoa.

## Provedores de Serviço

Podemos empregar empresas de terceiros e indivíduos pelos seguintes motivos:

*   Para facilitar nosso Serviço;
*   Para fornecer o Serviço em nosso nome;
*   Para realizar serviços relacionados ao Serviço; ou
*   Para nos auxiliar na análise de como nosso Serviço é usado.

O isolamento do sujeito (remoção de fundo) usa o **U²-Net**, um modelo incluído no app, inteiramente no seu dispositivo. Nada é baixado para isso e nenhuma imagem sai do dispositivo.

As **Linhas** desenhadas usam mais dois modelos (Informative Drawings, cerca de 34 MB no total) que não vêm no app. Na primeira vez que você ativa as Linhas, ou abre o aprendizado enquanto pinta, o app pergunta; se concordar, eles são baixados de huggingface.co. As solicitações não levam nada sobre você ou seus projetos; como em qualquer solicitação web, o servidor vê seu endereço IP. Depois disso rodam inteiramente no seu aparelho, offline.

Nos dispositivos compatíveis, o modo AR funciona com o **Google Play Services para RA (ARCore)**, fornecido pela Google LLC e regido pela [Política de Privacidade do Google](https://policies.google.com/privacy). O ARCore processa quadros da câmera e dados dos sensores de movimento para rastrear o dispositivo; veja os [requisitos de privacidade do ARCore](https://developers.google.com/ar/develop/privacy-requirements) do Google para saber o que ele coleta. Em dispositivos sem ARCore, o app usa seu próprio rastreamento e o ARCore nunca participa.

## Cloud Anchors

Em dispositivos cujo ARCore oferece suporte a Cloud Anchors, depois que você marca as bordas da parede (**Contorno da superfície**) e o AR tem uma âncora confiável, o aplicativo hospeda um **Cloud Anchor** do ARCore para que, numa visita posterior, as bordas voltem ao mesmo lugar. A hospedagem envia ao Google dados de características visuais dessa parede, extraídos da imagem da câmera. Quando você reabre um projeto com uma âncora hospedada, o aplicativo pede ao ARCore que a resolva, o que envia novamente dados visuais da câmera ao Google.

Nada disso acontece até que você permita. O aplicativo pergunta na primeira vez que você marca as bordas de uma parede, e em **Configurações → Privacidade → Cloud Anchors** você pode desativar a qualquer momento. O aplicativo pede que a âncora seja mantida por 1 dia, ou por 365 dias em versões com uma chave de API do ARCore, e guarda o ID da âncora no arquivo do projeto. Veja os [requisitos de privacidade do ARCore](https://developers.google.com/ar/develop/privacy-requirements) e a [Política de Privacidade](https://policies.google.com/privacy) do Google.

## Atualizações

O aplicativo procura uma versão mais nova ao iniciar, e nenhuma configuração desativa isso. Uma instalação feita pelo Google Play consulta o Google Play pela API de atualização no app. Qualquer outra instalação solicita ao GitHub (api.github.com) a lista pública de versões deste projeto. A solicitação não leva nada sobre seus projetos; como em qualquer solicitação web, o servidor vê seu endereço IP. Se houver uma versão mais nova, o aplicativo mostra uma janela, e nada é baixado ou instalado a menos que você escolha ir até lá.

A tela de Configurações também tem a entrada **Abrir a página de versões**, que abre github.com/HereLiesAz/GraffitiXR/releases no navegador.

## Segurança

Valorizamos sua confiança em nos fornecer suas Informações Pessoais, portanto, estamos nos esforçando para usar meios comercialmente aceitáveis de protegê-las. Mas lembre-se que nenhum método de transmissão pela internet ou método de armazenamento eletrônico é 100% seguro e confiável, e não podemos garantir sua segurança absoluta.

## Links para Outros Sites

Este Serviço pode conter links para outros sites. Se você clicar em um link de terceiros, você será direcionado para esse site. Observe que esses sites externos não são operados por nós. Portanto, aconselhamos fortemente que você reveja a Política de Privacidade desses sites. Não temos controle e não assumimos qualquer responsabilidade pelo conteúdo, políticas de privacidade ou práticas de quaisquer sites ou serviços de terceiros.

## Privacidade Infantil

Estes Serviços não se dirigem a menores de 13 anos. Não coletamos intencionalmente informações de identificação pessoal de crianças menores de 13 anos. Caso descubramos que uma criança menor de 13 anos nos forneceu informações pessoais, excluímos isso imediatamente de nossos servidores. Se você é um pai ou responsável e tem conhecimento de que seu filho nos forneceu informações pessoais, entre em contato conosco para que possamos tomar as ações necessárias.

## Mudanças nesta Política de Privacidade

Podemos atualizar nossa Política de Privacidade de tempos em tempos. Portanto, é aconselhável rever esta página periodicamente para quaisquer alterações. Iremos notificá-lo sobre quaisquer alterações publicando a nova Política de Privacidade nesta página.

Esta política é efetiva a partir de 2024-01-01.

## Fale Conosco

Se você tiver alguma dúvida ou sugestão sobre nossa Política de Privacidade, não hesite em nos contatar em https://github.com/HereLiesAz/GraffitiXR/issues.


---
*Documentação atualizada em 2026-09-04: corrigida a seção de Dados de Registro, que descrevia a coleta de dados de falha como automática e sem consentimento — o aplicativo, na verdade, exige um opt-in explícito (Configurações > Relatórios de falha, desativado por padrão) antes que qualquer relatório de falha saia do dispositivo, e o relatório é registrado como uma issue pública no GitHub, não enviado a "nossos servidores". A divulgação existente da verificação de atualizações via API do GitHub ganhou sua própria seção e foi esclarecido que ela é iniciada pelo usuário (botão "Verificar atualizações" em Configurações), não automática. Corrigida a descrição de licenciamento (o aplicativo é de código disponível, não de código aberto) e preenchidos os placeholders de data e contato. Atualização anterior: 2026-03-17, durante a fase de redesign do site e integração do Modo Estêncil (o Modo Estêncil foi removido do aplicativo desde então).*

*Documentação atualizada em 2026-12-25: informados a hospedagem e a resolução de Cloud Anchors do ARCore; corrigidas as seções de atualizações (o aplicativo verifica ao iniciar) e de relatórios de falha (versões publicadas nunca enviam).*

*Atualizado em 2026-12-29: os Cloud Anchors ficam desativados até que você permita.*
