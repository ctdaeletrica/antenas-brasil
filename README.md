# Antenas Brasil

App Android (7.0 ou mais novo) que mostra as cerca de 114 mil antenas de celular licenciadas no Brasil:
operadora, tecnologias, frequências, endereço e alcance estimado.

**Baixar:** [apk/AntenasBrasil.apk](apk/AntenasBrasil.apk)

## O que faz
- Mapa com filtro por operadora e por tecnologia (só 5G, por exemplo); os grupos mostram a proporção de cada uma
- Busca por endereço ou CEP, com pino para acertar o ponto no mapa, com o sinal provável de cada operadora
- Busca por cidade e lista das 30 antenas mais próximas, com distância e azimute
- "Minha antena": operadora, tecnologia, frequência e sinal medidos pelo celular, com a antena mais provável
- Linha no mapa do ponto até a antena provável de cada operadora, com a distância
- Ponto por latitude e longitude, digitadas ou coladas do Google Maps
- Fundo de ruas ou de satélite, com duas coleções de fotos
- Alcance estimado por tecnologia, com a sombra dos morros desenhada no mapa
- Funciona sem internet (menos o fundo do mapa, a busca de endereço e o relevo ainda não baixado) e tem modo escuro

## Atualização automática
1. Todo dia 3, `.github/workflows/atualizar-dados.yml` baixa o arquivo da Anatel, gera a base,
   publica em *Releases* e atualiza `dados.json`.
2. O app consulta `dados.json` uma vez por semana e, se houver base nova, baixa cerca de 7 MB,
   confere o SHA-256 e troca a base.

O repositório precisa ser público para o app conseguir baixar. Para atualizar na hora: aba *Actions*,
*Atualizar dados da Anatel*, *Run workflow*.

## Alcance estimado
Okumura-Hata até 1500 MHz e COST-231 acima, com torre de 30 m, celular a 1,5 m e perda máxima de 140 dB
ao ar livre (125 dB para sinal forte). O tipo de área vem da quantidade de locais com antena em 2 km.
COST-231 foi validado até 2 GHz: nas faixas de 2300 MHz para cima, inclusive o 5G, a incerteza é maior.
A Anatel não publica altura, potência nem azimute nesse arquivo, então **não é medição de cobertura**.

## Relevo
As altitudes vêm dos Terrain Tiles públicos na AWS (Mapzen; SRTM, GMTED2010, ETOPO1), baixadas quando necessário e
guardadas em cache. Para cada trajeto entram a altura da torre sobre o terreno médio (30 a 100 m) e a difração no
obstáculo principal (gume de faca, ITU-R P.526), descontada a do chão plano, que o Hata já contém. Saliências de até
5 m (rural) ou 10 m (urbano) são ignoradas. Sem internet, o app volta ao cálculo de terreno plano e avisa.

## Sinal provável
Para o ponto buscado, usa a mesma conta com a melhor antena de cada operadora e geração. A folga até a perda
máxima define a nota: 15 dB ou mais, forte; 5 a 15, médio; 0 a 5, fraco; abaixo disso, não deve pegar.

## Minha antena
Operadora, tecnologia, faixa, dBm e código da célula vêm do próprio celular. O arquivo da Anatel não traz o código
da célula, então a antena é **deduzida**: mesma operadora, tecnologia e faixa, com a menor perda esperada até você,
corrigida pelo avanço de tempo do 4G quando o aparelho informa.

## Compilar
```
gradle testDebugUnitTest assembleDebug
```
A versão de distribuição usa `antenas.jks` e `keystore.properties`, que ficam fora do repositório.

## Fontes
Dados: Anatel, dados abertos, estações licenciadas do SMP (CC-BY). Mapa: © colaboradores do OpenStreetMap.
Satélite: Esri, Vantor, Earthstar Geographics e comunidade GIS. O serviço é da Esri e segue os termos dela; antes de
distribuir o app em loja ou com fim comercial, use uma conta ArcGIS própria.
App independente, sem vínculo com a Anatel ou as operadoras.
