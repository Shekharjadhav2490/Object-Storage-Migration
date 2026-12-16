package com.wcc.migration.wcc;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.net.URI;
import java.net.http.HttpClient;
import java.time.Duration;
import java.time.LocalDate;
import java.util.HashSet;
import java.util.Set;
import java.util.function.Consumer;
import org.springframework.http.MediaType;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;
import org.springframework.web.util.UriComponentsBuilder;

public class OracleWccGateway implements WccGateway {
    private final RestClient client;
    private final ObjectMapper json;
    private final String base, queryTemplate;
    private final Set<String> buckets;
    private final int maxPages;
    private final Set<String> expectedCore;
    private final java.util.Map<String,String> tierRules;
    public OracleWccGateway(String base,String bearer,String user,String password,String queryTemplate,
                            Set<String> buckets,int maxPages,ObjectMapper json,Set<String> expectedCore,int requestsPerSecond) {
        this(base,bearer,user,password,queryTemplate,buckets,maxPages,json,expectedCore,requestsPerSecond,java.util.Map.of());
    }
    public OracleWccGateway(String base,String bearer,String user,String password,String queryTemplate,Set<String> buckets,int maxPages,ObjectMapper json,Set<String> expectedCore,int requestsPerSecond,java.util.Map<String,String> tierRules) {
        this.tierRules=java.util.Map.copyOf(tierRules);
        URI uri=URI.create(base);
        if(!"https".equalsIgnoreCase(uri.getScheme()) || uri.getHost()==null || uri.getUserInfo()!=null ||
            uri.getQuery()!=null || uri.getFragment()!=null || !uri.getPath().replaceAll("/+$","").endsWith("/documents/wcc/api/v1.1"))
            throw new IllegalArgumentException("WCC HTTPS REST base URL required");
        if(queryTemplate.isBlank() || !queryTemplate.contains("{from}") || !queryTemplate.contains("{toExclusive}"))
            throw new IllegalArgumentException("Approved WCC original-creation-date query template required");
        if(buckets.isEmpty() || (bearer.isBlank() && (user.isBlank() || password.isBlank())))
            throw new IllegalArgumentException("WCC authentication and allowed buckets required");
        this.base=base.replaceAll("/+$",""); this.queryTemplate=queryTemplate; this.buckets=buckets;
        this.json=json; this.maxPages=maxPages; this.expectedCore=Set.copyOf(expectedCore);
        var factory=new JdkClientHttpRequestFactory(HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(15))
            .followRedirects(HttpClient.Redirect.NEVER).build());
        factory.setReadTimeout(Duration.ofMinutes(5));
        var limiter=new ApiPacer(requestsPerSecond);
        client=RestClient.builder().requestFactory(factory).requestInterceptor((request,body,execution)->{
            limiter.acquire();return execution.execute(request,body);
        }).defaultHeaders(h->{
            h.setAccept(java.util.List.of(MediaType.APPLICATION_JSON));
            if(!bearer.isBlank())h.setBearerAuth(bearer);else h.setBasicAuth(user,password);
        }).build();
    }
    public void testConnection(){
        var root=get(UriComponentsBuilder.fromUriString(base+"/files/search/items").queryParam("limit",1).queryParam("fields","dDocName").build().encode().toUri());
        items(root);
    }
    private URI url(String path){return URI.create(base+path);}
    private JsonNode get(URI url){
        try{
            var response=client.get().uri(url).retrieve().toEntity(JsonNode.class);
            if(!response.getStatusCode().is2xxSuccessful() || response.getBody()==null)throw bad("Unexpected GET response");
            return response.getBody();
        }catch(RestClientResponseException e){throw http(e);}
        catch(RestClientException e){throw new WccFailure(null,"WCC_TRANSPORT","WCC read connection, timeout or response parsing failure",true);}
    }
    private WccFailure http(RestClientResponseException e){
        int s=e.getStatusCode().value();
        return new WccFailure(s,"WCC_HTTP_"+s,"WCC returned HTTP "+s+"; inspect restricted WCC logs for the server diagnostic",s==429||s>=500);
    }
    private WccFailure bad(String message){return new WccFailure(null,"WCC_CONTRACT",message,false);}
    private String required(JsonNode node,String key){
        String value=node.path(key).asText("");
        if(value.isBlank())throw bad("Missing WCC field: "+key);
        return value;
    }
    private long number(JsonNode node,String key){
        try{long n=Long.parseLong(required(node,key));if(n<0)throw new NumberFormatException();return n;}
        catch(NumberFormatException e){throw bad("Invalid WCC numeric field: "+key);}
    }
    private LocalDate date(JsonNode node,String key){
        try{return LocalDate.parse(required(node,key).substring(0,10));}
        catch(RuntimeException e){throw bad("Invalid WCC date field: "+key);}
    }
    private JsonNode items(JsonNode root){
        JsonNode items=root.path("items");
        if(!items.isArray())throw bad("Missing WCC items array");
        if(root.has("count") && root.path("count").asInt(-1)!=items.size())throw bad("WCC item count mismatch");
        return items;
    }
    @Override public void discover(LocalDate from,LocalDate to,String source,Consumer<Revision> consumer){
        String query=queryTemplate.replace("{from}",from.toString()).replace("{toExclusive}",to.plusDays(1).toString());
        int offset=0;
        Set<String> seen=new HashSet<>();
        for(int page=0;page<maxPages;page++){
            URI uri=UriComponentsBuilder.fromUriString(base+"/files/search/items")
                .queryParam("q","{q}").queryParam("fields","dDocName,dDocCreatedDate")
                .queryParam("orderBy","dDocName:Asc").queryParam("limit",100).queryParam("offset",offset)
                .encode().buildAndExpand(query).toUri();
            JsonNode root=get(uri), rows=items(root);
            if(!root.has("hasMore"))throw bad("WCC search has no pagination indicator");
            String moreText=root.path("hasMore").asText();
            if(!moreText.equalsIgnoreCase("true")&&!moreText.equalsIgnoreCase("false"))throw bad("Invalid WCC pagination indicator");
            boolean more=Boolean.parseBoolean(moreText);
            if(root.has("offset")&&root.path("offset").asInt(-1)!=offset)throw bad("WCC search offset mismatch");
            if(rows.isEmpty()&&more)throw bad("WCC returned an empty non-final page");
            for(JsonNode row:rows){
                String name=required(row,"dDocName");
                if(!seen.add(name))throw bad("Repeated search content ID; result set changed or pagination failed");
                LocalDate created=date(row,"dDocCreatedDate");
                if(created.isBefore(from)||created.isAfter(to))throw bad("Search returned content outside approved date range");
                URI versions=UriComponentsBuilder.fromUriString(base).pathSegment("files",name,"versions").build().encode().toUri();
                for(JsonNode v:items(get(versions))){
                    if(!source.equals(required(v,"xStorageRule")))continue;
                    String status=required(v,"dStatus");
                    if(!status.equalsIgnoreCase("RELEASED"))continue;
                    if(!v.hasNonNull("dIsCheckedOut") || !isNotCheckedOut(v))continue;
                    consumer.accept(new Revision(number(v,"dID"),required(v,"dDocName"),required(v,"dRevLabel"),
                        date(v,"dInDate"),source,number(v,"dFileSize")));
                }
            }
            if(!more)return;
            offset=Math.addExact(offset,rows.size());
        }
        throw bad("Search page safety limit reached; narrow the date range");
    }
    private boolean isNotCheckedOut(JsonNode node){
        String value=node.path("dIsCheckedOut").asText("");return value.equalsIgnoreCase("false")||value.equals("0");
    }
    @Override public Inspection inspect(Revision r,String target){
        URI uri=UriComponentsBuilder.fromUriString(base+"/files/.by.did/"+r.did())
            .queryParam("getFullInfo","True").queryParam("fields","docInfo.dID,docInfo.dDocName,docInfo.xStorageRule,docInfo.dStatus,docInfo.dIsCheckedOut,objectStorageInfo.*")
            .build().encode().toUri();
        JsonNode root=get(uri), doc=root.path("docInfo");
        long did=number(doc,"dID");String name=required(doc,"dDocName"),rule=required(doc,"xStorageRule");
        if(did!=r.did()||!name.equals(r.contentId()))throw bad("Revision identity changed");
        if(!required(doc,"dStatus").equalsIgnoreCase("RELEASED")||!doc.hasNonNull("dIsCheckedOut")||!isNotCheckedOut(doc))
            throw bad("Revision is not released or is checked out");
        boolean verified=false;
        if(target.equals(rule)){
            JsonNode objects=root.path("objectStorageInfo");
            if(objects.isArray()){
                boolean allValid=true,primary=false;var found=new HashSet<String>();
                for(JsonNode o:objects){
                    String tier=o.path("storageTier").asText("");
                    found.add(o.path("renditionId").asText("").toLowerCase(java.util.Locale.ROOT));
                    boolean valid=buckets.contains(o.path("bucketName").asText(""))&&!o.path("objectName").asText("").isBlank()
                        &&(tier.equals("Standard")||tier.equals("InfrequentAccess"))
                        &&tierRules.entrySet().stream().filter(e->e.getValue().equals(target)).allMatch(e->e.getKey().equals(tier));
                    long size=-1;try{size=Long.parseLong(o.path("size").asText(""));}catch(NumberFormatException ignored){}
                    allValid&=valid&&size>=0;
                    if(o.path("renditionId").asText().equalsIgnoreCase("primaryFile"))primary=valid&&size==r.bytes();
                }
                verified=allValid&&primary&&(!expectedCore.contains("web")||found.contains("webviewablefile"))&&(!expectedCore.contains("alternate")||found.contains("alternatefile"));
            }
        }
        return new Inspection(did,name,rule,verified);
    }
    @Override public Digest primaryDigest(Revision r,long maxBytes){
        return digest(url("/files/.by.did/"+r.did()+"/data"),r.bytes(),maxBytes);
    }
    @Override public java.util.Map<String,Digest> additionalDigests(Revision r,long maxBytes){
        var result=new java.util.TreeMap<String,Digest>();
        long used=0;
        for(String core:expectedCore){
            URI uri=UriComponentsBuilder.fromUriString(base+"/files/.by.did/"+r.did()+"/data").queryParam("rendition",core).build().encode().toUri();
            var d=digest(uri,-1,maxBytes-used);used=Math.addExact(used,d.bytes());result.put("core:"+core,d);
        }
        JsonNode root=get(url("/files/.by.did/"+r.did()+"/attachments/"));
        var rows=items(root);
        if(rows.size()>100||root.path("hasMore").asBoolean(false))throw bad("Attachment inventory exceeds pilot limit or is paginated");
        if(!root.has("count")||root.path("count").asInt(-1)!=rows.size())throw bad("Attachment inventory count not confirmed");
        for(JsonNode row:rows){
            String name=required(row,"extRenditionName");
            if(name.length()>250||name.equals(".")||name.equals("..")||name.contains("/")||name.contains("\\")||name.chars().anyMatch(Character::isISOControl))throw bad("Unsafe attachment identifier");
            URI uri=UriComponentsBuilder.fromUriString(base).pathSegment("files",".by.did",Long.toString(r.did()),"attachments",name,"data").build().encode().toUri();
            var d=digest(uri,number(row,"extRenditionFileSize"),maxBytes-used);used=Math.addExact(used,d.bytes());
            if(result.put("attachment:"+name,d)!=null)throw bad("Duplicate attachment identifier");
        }
        return result;
    }
    private Digest digest(URI uri,long expected,long maxBytes){
        if(expected>maxBytes||maxBytes<0)throw new WccFailure(null,"CHECKSUM_SIZE_LIMIT","Rendition exceeds pilot checksum size limit",false);
        try{
            return client.get().uri(uri)
                .accept(MediaType.APPLICATION_OCTET_STREAM).header("Accept-Encoding","identity")
                .exchange((request,response)->{
                    int status=response.getStatusCode().value();
                    if(status!=200)throw new WccFailure(status,"CHECKSUM_READ_HTTP","Rendition download HTTP "+status,status==429||status>=500);
                    var type=response.getHeaders().getContentType();
                    if(type==null||!MediaType.APPLICATION_OCTET_STREAM.isCompatibleWith(type))
                        throw bad("Unexpected primary download media type; verify WCC contract");
                    String encoding=response.getHeaders().getFirst("Content-Encoding");
                    if(encoding!=null&&!encoding.equalsIgnoreCase("identity"))throw bad("Unexpected encoded download");
                    java.security.MessageDigest md;
                    try{md=java.security.MessageDigest.getInstance("SHA-256");}
                    catch(java.security.NoSuchAlgorithmException e){throw new IllegalStateException(e);}
                    long bytes=0;
                    try(var stream=response.getBody()){
                        byte[] block=new byte[65536];int n;
                        while((n=stream.read(block))!=-1){
                            bytes=Math.addExact(bytes,n);
                            if(bytes>maxBytes||(expected>=0&&bytes>expected))throw bad("Rendition stream exceeds expected size or limit");
                            md.update(block,0,n);
                        }
                    }
                    if(expected>=0&&bytes!=expected)throw bad("Rendition stream size does not match discovery");
                    return new Digest(java.util.HexFormat.of().formatHex(md.digest()),bytes);
                });
        }catch(RestClientException e){throw new WccFailure(null,"CHECKSUM_READ_TRANSPORT","Rendition download failed",true);}
    }
    @Override public int migrate(Revision r,String target){
        try{
            var form=new LinkedMultiValueMap<String,Object>();
            form.add("metadataValues",json.writeValueAsString(java.util.Map.of("xStorageRule",target)));
            var response=client.put().uri(url("/files/.by.did/"+r.did())).contentType(MediaType.MULTIPART_FORM_DATA)
                .body(form).retrieve().toBodilessEntity();
            int status=response.getStatusCode().value();
            if(status!=204)throw new WccFailure(status,"WCC_UNEXPECTED_WRITE","Unexpected migration response; reconcile before retry",false);
            return status;
        }catch(RestClientResponseException e){throw http(e);}
        catch(com.fasterxml.jackson.core.JsonProcessingException e){throw bad("Cannot serialize migration request");}
        catch(RestClientException e){throw new WccFailure(null,"WCC_WRITE_TRANSPORT","Migration response unknown; reconcile before retry",false);}
    }
}
