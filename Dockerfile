# Ucunu da (order, inventory, payment) ayni Dockerfile ile imaja ceviriyoruz.
# Hangi servisin imaji uretilecegini --build-arg ile veriyoruz:
#
#   docker build -t orbitpay-order-service \
#       --build-arg SERVICE_MODULE=services/order-service --build-arg SERVICE_PORT=8081 .
#
# NEDEN TEK DOSYA? Uc servis de ayni kaliptan geliyor. Her birine ayri Dockerfile yazsaydik ucunu de
# ayri ayri guncellemek zorunda kalirdik (biri unutulur, ayarlar birbirinden kopar).
#
# NEDEN CONTEXT KOKTE ("."), servis klasorunde degil? Servisler libs/ icindeki ortak modullere
# (common-events, outbox, security) bagimli. Docker sadece "context" icindeki dosyalari gorur.
# Context sadece servis klasoru olsaydi ortak moduller gorunmez ve build patlardi.
# =====================================================================================

# Java surumu. Payment servisi Java 25 icin derleniyor, o yuzden hepsi 25.
ARG JAVA_VERSION=25

# -------------------------------------------------------------------------------------
# ASAMA 1: BUILD -- kodu derle, jar'i uret, katmanlara ayir.
# Bu asama imajin SONUNDA YOKTUR: icindeki Maven, JDK ve kaynak kod son imaja girmez.
# (Cok asamali build'in amaci bu: son imaj kucuk ve guvenli kalir.)
# -------------------------------------------------------------------------------------
FROM eclipse-temurin:${JAVA_VERSION}-jdk-noble AS build
WORKDIR /src

# ARG'lar her asamada yeniden tanimlanmali, yoksa o asamada gorunmez.
ARG SERVICE_MODULE

# Once Maven wrapper ve kok pom: bunlar nadiren degisir.
COPY .mvn .mvn
COPY mvnw pom.xml ./
# Windows'ta duzenlenen mvnw satir sonu (CRLF) Linux'ta "bad interpreter" hatasi verir. Garantiye alalim.
RUN sed -i 's/\r$//' mvnw && chmod +x mvnw

# Sonra kaynak kod: sik degisir.
COPY libs libs
COPY services services

# --mount=type=cache: Maven'in indirdigi kutuphaneleri (~/.m2) build'ler arasinda saklar.
# Kod degisince her seferinde internetten yeniden indirmeyiz, build dakikalardan saniyelere iner.
# -pl <modul> -am : sadece bu servisi ve ona bagli ortak modulleri derle (digerlerini degil).
# -Dmaven.test.skip=true : testler imaj build'inde calismaz. Testleri CI'daki ayri adim calistirir.
RUN --mount=type=cache,target=/root/.m2 \
    ./mvnw -B -ntp -pl ${SERVICE_MODULE} -am package -Dmaven.test.skip=true

# Spring Boot jar'ini KATMANLARA ayir (bagimliliklar / SNAPSHOT'lar / bizim kod).
# Neden: Kodu degistirince sadece "bizim kod" katmani degisir (kucuk, KB'lar).
# Bagimlilik katmani (buyuk, MB'lar) ayni kalir, Docker onu yeniden yuklemez. Deploy hizlanir.
RUN cp ${SERVICE_MODULE}/target/*.jar /tmp/application.jar \
 && java -Djarmode=tools -jar /tmp/application.jar extract --layers --destination /extracted

# -------------------------------------------------------------------------------------
# ASAMA 2: RUNTIME -- sadece calistirmak icin gereken minimum.
# JDK degil JRE: derleyici ve gelistirme araclari yok, imaj daha kucuk ve saldiri yuzeyi daha az.
# -------------------------------------------------------------------------------------
FROM eclipse-temurin:${JAVA_VERSION}-jre-noble AS runtime

# Uygulama root olarak CALISMAMALI. Biri uygulamada acik bulup icerigi ele gecirirse
# container icinde root yetkisi olmasin diye ozel, yetkisiz bir kullanici olusturuyoruz.
RUN groupadd --system app && useradd --system --gid app --no-create-home app

WORKDIR /application

# Katmanlar en az degisenden en cok degisene dogru kopyalanir (Docker cache'i icin onemli sira).
COPY --from=build --chown=app:app /extracted/dependencies/ ./
COPY --from=build --chown=app:app /extracted/spring-boot-loader/ ./
COPY --from=build --chown=app:app /extracted/snapshot-dependencies/ ./
COPY --from=build --chown=app:app /extracted/application/ ./

USER app

# Container'a verilen hafizanin %75'ini JVM kullansin (varsayilan sadece %25).
# OutOfMemory olursa JVM hemen kapansin: Docker/Kubernetes de container'i yeniden baslatsin,
# "yari olu" halde takili kalmasin.
ENV JAVA_TOOL_OPTIONS="-XX:MaxRAMPercentage=75.0 -XX:+ExitOnOutOfMemoryError"

# EXPOSE sadece bir belge notudur ("bu servis bu portu dinler"), portu gercekten acmaz.
ARG SERVICE_PORT=8080
EXPOSE ${SERVICE_PORT}

ENTRYPOINT ["java", "-jar", "application.jar"]