package br.com.antenasbrasil;

import org.osmdroid.tileprovider.tilesource.OnlineTileSourceBase;
import org.osmdroid.util.MapTileIndex;

/** Imagem de satélite da Esri e as camadas transparentes de ruas e nomes que vão por cima dela. */
final class Esri extends OnlineTileSourceBase {
    static final String CREDIT = "Imagens: Esri, Vantor, Earthstar Geographics";
    static final String PHOTOS = "https://server.arcgisonline.com/ArcGIS/rest/services/World_Imagery/MapServer/tile/";
    /** Outra coleção da Esri, de datas diferentes e muitas vezes mais nítida no interior. A Esri prevê desligá-la em março de 2028. */
    static final String PHOTOS2 = "https://clarity.maptiles.arcgis.com/arcgis/rest/services/World_Imagery/MapServer/tile/";
    static final Esri IMAGERY2 = new Esri("esri-satelite2", PHOTOS2, ".jpg");
    static final Esri IMAGERY = new Esri("esri-satelite", PHOTOS, ".jpg");
    static final Esri ROADS = new Esri("esri-ruas", service("Reference/World_Transportation"), ".png");
    static final Esri NAMES = new Esri("esri-nomes", service("Reference/World_Boundaries_and_Places"), ".png");

    private Esri(String id, String base, String ending) {
        super(id, 0, 19, 256, ending,
            new String[]{base}, CREDIT);
    }

    private static String service(String name) {
        return "https://server.arcgisonline.com/ArcGIS/rest/services/" + name + "/MapServer/tile/";
    }

    @Override public String getTileURLString(long i) {
        // Sem imagem nesse zoom responde 404, e o mapa amplia a do zoom anterior em vez de mostrar "sem dados".
        return getBaseUrl() + MapTileIndex.getZoom(i) + "/" + MapTileIndex.getY(i) + "/" + MapTileIndex.getX(i) + "?blankTile=false";
    }
}
