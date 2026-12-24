package org.Cry_Legende.sHDuels;

/** La vie d'un joueur écrite en cœurs, comme sa barre la montre : « 4,5 cœurs », « 1 cœur ». */
final class Coeurs {

    private Coeurs() {
    }

    /**
     * @param vie     points de vie, deux par cœur ; un demi-cœur entamé compte, comme à l'écran
     * @param coeur   le mot au singulier : en français le pluriel commence à deux (« 1,5 cœur »)
     * @param pluriel le mot au pluriel
     */
    static String ecrire(double vie, String coeur, String pluriel) {
        int demis = (int) Math.ceil(vie);
        return demis / 2 + (demis % 2 == 0 ? " " : ",5 ") + (demis < 4 ? coeur : pluriel);
    }
}
