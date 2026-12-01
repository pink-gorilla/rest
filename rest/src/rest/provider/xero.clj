(ns rest.provider.xero
  (:require
   [taoensso.timbre :as timbre :refer [debug info warn error]]
   [jsonista.core :as j] ; json read/write
   [martian.core :as martian]
   [schema.core :as s]
   [martian.interceptors :as interceptors]
   [martian.clj-http :as martian-http]
   [rest.oauth2 :refer [martian-oauth2 add-authentication-header add-no-cookie-header]]))

(defn parse-json [json]
  (j/read-value json j/keyword-keys-object-mapper))

(def endpoints
  [{:route-name :userinfo
    :summary "user info"
    :method :get
    :path-parts ["/api.xro/2.0/Organisation"]
    :produces ["application/json"]
    :consumes ["application/json"]}
   {:route-name :tenants
    :summary "list tenants"
    :method :get
    :path-parts ["/connections"]
    :produces ["application/json"]
    :consumes ["application/json"]}
   ; CONTACT / GROUP
   {:route-name :contact-list
    :summary "list contacts"
    :method :get
    :path-parts ["/api.xro/2.0/Contacts/"]
    :produces ["application/json"]
    :consumes ["application/json"]}
   {:route-name :contact
    :summary "get contact"
    :method :get
    :path-parts ["/api.xro/2.0/Contacts/" :contact-id]
    :path-schema {:contact-id s/Str}
    :produces ["application/json"]
    :consumes ["application/json"]}
   {:route-name :contact-create
    :summary "creates/updates contacts"
    :method :post
    :path-parts ["/api.xro/2.0/Contacts/"]
    :body-schema {:c s/Any}
    :produces ["application/json"]
    :consumes ["application/json"]}
   #_{:route-name :contact-update ; post works for update; put is not needed
      :summary "update contact"
      :method :put
      :path-parts ["/api.xro/2.0/Contacts/" :contact-id]
      :path-schema {:contact-id s/Str}
      :body-schema {:c {:Contacts s/Any}}
      :produces ["application/json"]
      :consumes ["application/json"]}
   {:route-name :add-contacts-to-group
    :summary "adds contacts to contact-group"
    :method :put
    :path-parts ["/api.xro/2.0/ContactGroups/" :group-id "/Contacts"]
    :path-schema {:group-id s/Str}
    :body-schema {:c {:Contacts s/Any}}
    :produces ["application/json"]
    :consumes ["application/json"]}
   {:route-name :contact-groups
    :summary "list contact-group"
    :method :get
    :path-parts ["/api.xro/2.0/ContactGroups"]
    :produces ["application/json"]
    :consumes ["application/json"]}
   {:route-name :contact-group
    :summary "get contact-group"
    :method :get
    :path-parts ["/api.xro/2.0/ContactGroups/" :group-id]
    :path-schema {:group-id s/Str}
      ;:body-schema {:c {:Contacts s/Any}}
    :produces ["application/json"]
    :consumes ["application/json"]}
   ;; INVOICE
   {:route-name :invoice
    :summary "get invoice"
    :method :get
    :path-parts ["/api.xro/2.0/Invoices/" :invoice-id]
    :path-schema {:invoice-id s/Str}
    :produces ["application/json"]
    :consumes ["application/json"]}
   {:route-name :invoice-list
    :summary "list invoices"
    :method :get
    :path-parts ["/api.xro/2.0/Invoices/"]
    :query-schema {s/Any s/Any}
    :produces ["application/json"]
    :consumes ["application/json"]}
   {:route-name :invoice-list-since
    :summary "list invoices modified-since"
    :method :get
    :path-parts ["/api.xro/2.0/Invoices/"]
    :query-schema {s/Any s/Any}
    :produces ["application/json"]
    :consumes ["application/json"]}
   {:route-name :branding-themes
    :summary "list branding-themes"
    :method :get
    :path-parts ["/api.xro/2.0/BrandingThemes"]
    :produces ["application/json"]
    :consumes ["application/json"]}
   {:route-name :invoice-create
    :summary "creates invoices"
    :method :post
    :path-parts ["/api.xro/2.0/Invoices/"]
   ;:path-schema {:contact-id s/Str}
    :body-schema {:c {:invoices s/Any}}
    :produces ["application/json"]
    :consumes ["application/json"]}
   ;; PRODUCT
   {:route-name :product-list
    :summary "list products"
    :method :get
    :path-parts ["/api.xro/2.0/Items/"]
    :query-schema {s/Any s/Any}
    :produces ["application/json"]
    :consumes ["application/json"]}
   {:route-name :product
    :summary "get product"
    :method :get
    :path-parts ["/api.xro/2.0/Items/" :item-id]
    :path-schema {:item-id s/Str}
    :produces ["application/json"]
    :consumes ["application/json"]}
   {:route-name :product-create
    :summary "creates products"
    :method :put
    :path-parts ["/api.xro/2.0/Items/"]
    :body-schema {:c {:Items s/Any}}
    :produces ["application/json"]
    :consumes ["application/json"]}
   {:route-name :product-update
    :summary "updates a product"
    :method :post
    :path-parts ["/api.xro/2.0/Items/" :item-id]
    :path-schema {:item-id s/Str}
    :body-schema {:c {:Items s/Any}}
    :produces ["application/json"]
    :consumes ["application/json"]}
   ;; PO
   {:route-name :order-list
    :summary "list orders"
    :method :get
    :path-parts ["/api.xro/2.0/PurchaseOrders/"] ; https://api.xero.com/api.xro/2.0/
    :query-schema {s/Any s/Any}
    :produces ["application/json"]
    :consumes ["application/json"]}
   ;; REPORT
   {:route-name :report
    :summary "xero report"
    :method :get
    :path-parts ["/api.xro/2.0/Reports/" :report-name] ; https://api.xero.com/api.xro/2.0/BankSummary
    :path-schema {:report-name s/Str}
    :query-schema {s/Any s/Any}
    :produces ["application/json"]
    :consumes ["application/json"]}])

; :path-schema {:id s/Int}
; :query-schema {:q s/Str}

(defn martian-xero [this]
  (let [m (martian-oauth2 this
                          :xero
                          "https://api.xero.com"
                          endpoints)]
    m))

;; XERO-TENANT

(defn- add-tenant-header [tenant-id]
  {:name ::add-tenant-header
   :enter (fn [ctx]
            (assoc-in ctx
                      [:request :headers "Xero-Tenant-Id"]
                      tenant-id))})

(defn- interceptors-tenant [this tenant-id]
  (concat
   martian/default-interceptors
   [(add-authentication-header this :xero)
    (add-tenant-header tenant-id)
    add-no-cookie-header
    interceptors/default-encode-body
    interceptors/default-coerce-response
    martian-http/perform-request]))

(defn martian-xero-tenant
  ([this tenant-id]
   (martian-xero-tenant this endpoints tenant-id))
  ([this endpoints tenant-id]
   (let [m (martian-http/bootstrap
            "https://api.xero.com"
            endpoints
            {:interceptors (interceptors-tenant this tenant-id)})]
     m)))

;; XERO-TENANT-SINCE

(defn- add-modified-since-header [dt]
  {:name ::add-modified-since-header
   :enter (fn [ctx]
            (assoc-in ctx
                      [:request :headers "If-Modified-Since"]
                      dt))})

(defn- interceptors-tenant-since [this tenant-id since]
  (concat
   (interceptors-tenant this tenant-id)
   [(add-modified-since-header since)]))

(defn martian-xero-tenant-since [this tenant-id since]
  (martian-http/bootstrap
   "https://api.xero.com"
   endpoints
   {:interceptors (interceptors-tenant-since this tenant-id since)}))

(defn re-throw [ex]
  (let [data (ex-data ex)
        _ (warn "xero ex data keys: " (keys data))
        status (:status data)
        headers (:headers data)
        body (when (contains? #{400 403} (:status data))
               (try
                     ;(println "xero-req is error - parsing body..")
                 (parse-json (:body data))
                 (catch Exception _jsex
                   (error "xero err body parsing failed.")
                   nil)))]
    #_(println "xero req " req-type req-opts " failed: "
               (select-keys data [:reason-phrase :type
                                  :status :length
                                  :body]))
    (cond
      body (do (warn "parsed body: " body)
               (if-let [detail (get body :Detail)]
                 (throw (ex-info (str "xero api request failed: " detail)
                                 {:body body}))
                 (throw (ex-info "xero error" {:error body}))))
      headers (let [;_ (warn "parsed headers: " headers)
                    headers-short (select-keys headers ["X-DayLimit-Remaining"
                                                        "X-Rate-Limit-Problem"
                                                        "Retry-After"
                                                        "X-AppMinLimit-Remaining"
                                                        "X-MinLimit-Remaining"])]
                (warn "xero-rate-limit headers: " headers-short)
                (throw ex))
      
      :else
      (throw ex))))

(defmacro with-sane-exception [body]
  `(try
     ~body
     (catch Exception ex#
       (re-throw ex#))))


(defn xero-request
  ([m req-type req-opts]
   (xero-request m req-type req-opts nil))
  ([m req-type req-opts extract-type]
   (with-sane-exception
     (let [body (-> (martian/response-for m req-type req-opts)
                    :body)]
       (if extract-type
         (extract-type body)
         body)))))

; import failed:  :xero-contacts-recent error:  Interceptor Exception: clj-http: status 429
; 2026-03-08T01:21:48.891Z localhost WARN [rest.provider.xero:201] - xero ex data keys:
; (:headers :status :body)

; X-Rate-Limit-Problem: minute-limit
; X-Rate-Limit-Problem: day-limit
; minute-limit	> 60 requests/minute
; day-limit	> 5000 requests/day
; concurrent-limit	> 5 concurrent requests

; Retry-After: 30
; Meaning: wait 30 seconds before retrying
