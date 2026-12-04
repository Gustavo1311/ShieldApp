package shield;

/** Something Shield OS could not do or did not allow. */
public class ShieldException extends RuntimeException {
    /** Error number of the system: 2 not found, 13 not allowed, 113 blocked by the firewall... */
    public final int code;

    ShieldException(int code, String what) {
        super(explain(code) + (what.isEmpty() || what.length() > 200 ? "" : ": " + what));
        this.code = code;
    }

    private static String explain(int code) {
        boolean en = Start.english;
        switch (code) {
            case 2: return en ? "Not found" : "Não encontrado";
            case 11: return en ? "Too many requests at once" : "Pedidos demais ao mesmo tempo";
            case 13: return en ? "Not allowed. Declare the permission in shield.txt and turn it on in Programs and in Privacy"
                    : "Sem permissão. Declare a permissão no shield.txt e ligue em Programas e em Privacidade";
            case 17: return en ? "It already exists" : "Já existe";
            case 20: return en ? "It is not a folder" : "Não é uma pasta";
            case 21: return en ? "It is a folder" : "É uma pasta";
            case 22: return en ? "Invalid name or address" : "Nome ou endereço inválido";
            case 27: return en ? "The file is too big" : "O arquivo é grande demais";
            case 28: return en ? "No space left" : "Falta espaço";
            case 39: return en ? "The folder is not empty" : "A pasta não está vazia";
            case 113: return en ? "The firewall blocked this address. Allow it in the Terminal: sudo fw allow <site>"
                    : "O firewall bloqueou este endereço. Libere no Terminal: sudo fw allow <site>";
            default: return en ? "It did not work (error " + code + ")" : "Não funcionou (erro " + code + ")";
        }
    }
}
