# Cloud Run service for the API (Spring Boot). Rendered by deploy.sh (envsubst) and applied with
# `gcloud run services replace`. Placeholder values come from deploy.sh.
apiVersion: serving.knative.dev/v1
kind: Service
metadata:
  name: ${API_SERVICE}
  labels:
    cloud.googleapis.com/location: ${REGION}
  annotations:
    run.googleapis.com/ingress: ${INGRESS}
spec:
  template:
    metadata:
      annotations:
        autoscaling.knative.dev/minScale: "${MIN_INSTANCES}"
        autoscaling.knative.dev/maxScale: "${MAX_INSTANCES}"
        run.googleapis.com/cpu-throttling: "false"
        run.googleapis.com/startup-cpu-boost: "true"
        run.googleapis.com/execution-environment: gen2
        run.googleapis.com/network-interfaces: '[{"network":"${NETWORK}","subnetwork":"${SUBNET}"}]'
        run.googleapis.com/vpc-access-egress: private-ranges-only
    spec:
      serviceAccountName: ${RUN_SA}
      containerConcurrency: 80
      timeoutSeconds: 60
      containers:
        - image: ${API_IMAGE}
          ports:
            - name: http1
              containerPort: 8080
          resources:
            limits:
              cpu: "${CPU}"
              memory: ${MEMORY}
          env:
            - name: SPRING_PROFILES_ACTIVE
              value: gcp
            - name: DB_URL
              value: jdbc:postgresql://${DB_IP}:5432/pgcontrol
            - name: DB_USER
              value: pgcontrol
            - name: DB_POOL_SIZE
              value: "${DB_POOL_SIZE}"
            - name: APP_PUBLIC_BASE_URL
              value: ${PUBLIC_URL}
            - name: APP_CORS_ORIGINS
              value: ${CORS_ORIGINS}
            - name: APP_STORAGE_DIR
              value: /data
            - name: APP_AUTH_RATE_LIMIT
              value: "30"
            - name: DB_PASSWORD
              valueFrom: {secretKeyRef: {name: pgcontrol-db-password, key: latest}}
            - name: APP_JWT_SECRET
              valueFrom: {secretKeyRef: {name: pgcontrol-jwt-secret, key: latest}}
            - name: APP_ID_ENCRYPTION_KEY
              valueFrom: {secretKeyRef: {name: pgcontrol-id-key, key: latest}}
            - name: APP_JOBS_TOKEN
              valueFrom: {secretKeyRef: {name: pgcontrol-jobs-token, key: latest}}
            - name: APP_ADMIN_TOKEN
              valueFrom: {secretKeyRef: {name: pgcontrol-admin-token, key: latest}}
          volumeMounts:
            - name: uploads
              mountPath: /data
          startupProbe:
            httpGet: {path: /actuator/health/readiness, port: 8080}
            initialDelaySeconds: 5
            periodSeconds: 5
            timeoutSeconds: 3
            failureThreshold: 36
          livenessProbe:
            httpGet: {path: /actuator/health/liveness, port: 8080}
            periodSeconds: 30
            timeoutSeconds: 5
            failureThreshold: 3
      volumes:
        - name: uploads
          csi:
            driver: gcsfuse.run.googleapis.com
            volumeAttributes:
              bucketName: ${BUCKET}
              mountOptions: "uid=10001,gid=10001,implicit-dirs"
