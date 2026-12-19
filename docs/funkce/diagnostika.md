# Diagnostika připojení

V Přehledu otevřete nabídku ⋮ a zvolte **Diagnostika připojení**. Když Android hlásí neověřený internet nebo přihlašovací portál, stejná akce je přímo na kartě Připojení. Klepnutí spustí jedno měření na aktivní síti aplikace. Na jedné kartě se zobrazí závěr, doporučená akce a šest kroků.

| Krok | Co se měří a jak číst výsledek |
|---|---|
| Připojení | Typ aktivní sítě. U Wi-Fi také dostupné RSSI v dBm a upozornění na slabý signál podle stupnice Přehledu. U VPN jde měření tunelem. U mobilní sítě se rádiové údaje Wi-Fi vynechávají. |
| IP adresa | IPv4 a dostupná IPv6 rozhraní. IPv4 v rozsahu 169.254.0.0/16 je vodítko k chybějícímu DHCP. Samotná adresa neprokazuje, že DHCP server neodpověděl. |
| Brána | Jedno ICMP echo na výchozí bránu Wi-Fi. Přednost má IPv4, při výhradně IPv6 bráně se použije ICMPv6. Pokud Android ověřil internet nebo odpověděl vzdálený cíl, tichá brána dostane neutrální stav „Poznámka“. Bez takového důkazu zůstává upozornění. Na jiném transportu se krok přeskočí. |
| DNS | Dotaz A přes systémový resolver vybrané sítě na aktuální jméno z nastavení cíle latence Přehledu. Úspěch vyžaduje odpověď s adresou. Karta uvádí režim Soukromého DNS. Neúspěch jednoho jména se může týkat jen jeho záznamu. |
| Internet | Jedno ICMP echo na aktuální IPv4 cíl latence Přehledu a samostatně stav systémového ověření. Vlastní lokální cíl dokládá jen cestu k tomuto cíli. |
| Přihlašovací portál | Přítomnost portálu oznamuje Android příznakem u stejné sítě. NetKit neotevírá URL ani nevysílá HTTP požadavek. |

## Jak vzniká doporučení

- Bez aktivní sítě karta nabídne nastavení Wi-Fi. Chybějící údaje nebo nepřístupná sonda mají stav „Neznámé“.
- Systémem ohlášený portál má přednost. Tlačítko **Přihlásit k síti** otevře systémový panel připojení. Přímý vstup do portálu nabízí přihlašovací oznámení Androidu.
- Samotná link-local IPv4 při chybějící použitelné IPv6 a bez důkazu IP konektivity vede k doporučení prověřit DHCP.
- Při selhání DNS a dostupném veřejném IP cíli nebo systémem ověřeném internetu karta doporučí ověřit jméno a resolver. Při vlastním poskytovateli Soukromého DNS nabídne systémová nastavení sítí.
- Odpověď brány spolu se selháním DNS i vzdáleného IP cíle při neověřeném internetu vede k doporučení prověřit cestu za bránou. Tiché ICMP samo k tomuto závěru nestačí.
- Při úspěchu obou sond a systémovém ověření jsou měřené cíle dostupné. Pokud Android ověřil internet a DNS odpovědělo, krok Internet je v pořádku i bez potvrzené odpovědi na echo. Karta uvede jako možné vysvětlení filtr ICMP nebo chybějící IPv4 cestu ke zvolenému cíli. Platí to i pro vlastní místní cíl a pro nedostupný výsledek sondy. Zbývající kombinace vedou k výsledku „Příčinu nelze z měření určit“.

## Limity a sdílení

Snímek parametrů sítě má rozpočet 2 s. Brána, DNS a internetový cíl běží paralelně, nejvýše po jedné sondě. Echo čeká 2 s, DNS 3 s, každá větev má vnější limit 4 s. Celkový limit zobrazeného běhu je 15 s. Zrušení, návrat, změna záložky nebo odchod do pozadí běh zastaví. Otočení displeje nechá běžící měření doběhnout. Nastavení aplikace v záhlaví překryje kartu. Zpět vrátí hotový výsledek, pokud stále patří aktivní síti. Po návratu ze systémového i aplikačního nastavení karta obnoví sledování sítě, takže výsledek zneplatní i pozdější přechod na jinou síť. Klepnutí na záložku nebo otevření cíle z widgetu či zkratky diagnostiku zavře. **Zkusit znovu** pořídí nový snímek.

Výsledek zůstává v paměti. **Sdílet** předá systémovému výběru závěr, stavy kroků a pouze číselné lokální adresy rozhraní a brány podle pravidel diagnostického reportu. SSID, BSSID, veřejná IPv4/IPv6, jméno DNS, název poskytovatele Soukromého DNS ani zvolený IP cíl v textu nejsou. Příjemce může ze soukromých adres poznat adresaci místní sítě.
