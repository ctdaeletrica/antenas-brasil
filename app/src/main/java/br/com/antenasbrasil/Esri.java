package br.com.antenasbrasil;

import org.osmdroid.tileprovider.tilesource.OnlineTileSourceBase;
import org.osmdroid.util.MapTileIndex;

/** Imagem de satélite da Esri e as camadas transparentes de ruas e nomes que vão por cima dela. */
final class Esri extends OnlineTileSourceBase {
    static final String CREDIT = "Imagens: Esri, Vantor, Earthstar Geographics";
    static final String PHOTOS = "https://server.arcgisonline.com/ArcGIS/rest/services/World_Imagery/MapServer/tile/";
    static final Esri IMAGERY = new Esri("esri-satelite", "World_Imagery", ".jpg");
    static final Esri ROADS = new Esri("esri-ruas", "Reference/World_Transportation", ".png");
    static final Esri NAMES = new Esri("esri-nomes", "Reference/World_Boundaries_and_Places", ".png");

    private Esri(String id, String service, String ending) {
        super(id, 0, 19, 256, ending,
            new String[]{"https://server.arcgisonline.com/ArcGIS/rest/services/" + service + "/MapServer/tile/"}, CREDIT);
    }

    @Override public String getTileURLString(long i) {
        // Sem imagem nesse zoom responde 404, e o mapa amplia a do zoom anterior em vez de mostrar "sem dados".
        return getBaseUrl() + MapTileIndex.getZoom(i) + "/" + MapTileIndex.getY(i) + "/" + MapTileIndex.getX(i) + "?blankTile=false";
    }
}
