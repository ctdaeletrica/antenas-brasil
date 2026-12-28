package br.com.antenasbrasil;

/** Uma estação, ou um grupo de estações quando count > 1. */
final class Site {
    double lat, lon;
    int count = 1, op;
    int[] mix;
    String station, operator, tech, bands, address, city, uf;
    double distance = -1, bearing;
    Relief relief = Relief.FLAT;
}
