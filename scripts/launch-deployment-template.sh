#!/bin/bash
source config.sh

echo "Creating DynamoDB tables..."
aws dynamodb create-table \
    --table-name CNV-Metrics-Fractals \
    --attribute-definitions AttributeName=bucketKey,AttributeType=S \
    --key-schema AttributeName=bucketKey,KeyType=HASH \
    --billing-mode PAY_PER_REQUEST 2>/dev/null

aws dynamodb create-table \
    --table-name CNV-Metrics-GrayScott \
    --attribute-definitions AttributeName=bucketKey,AttributeType=S \
    --key-schema AttributeName=bucketKey,KeyType=HASH \
    --billing-mode PAY_PER_REQUEST 2>/dev/null

aws dynamodb create-table \
    --table-name CNV-Metrics-DNA \
    --attribute-definitions AttributeName=bucketKey,AttributeType=S \
    --key-schema AttributeName=bucketKey,KeyType=HASH \
    --billing-mode PAY_PER_REQUEST 2>/dev/null

# Tabelas de treino base para retreino dos Model 2 (PK = rowId, uma linha por amostra)
echo "Creating training base tables..."

aws dynamodb create-table \
    --table-name CNV-TrainingBase-Fractals \
    --attribute-definitions AttributeName=rowId,AttributeType=S \
    --key-schema AttributeName=rowId,KeyType=HASH \
    --billing-mode PAY_PER_REQUEST 2>/dev/null

aws dynamodb create-table \
    --table-name CNV-TrainingBase-GrayScott-NoStop \
    --attribute-definitions AttributeName=rowId,AttributeType=S \
    --key-schema AttributeName=rowId,KeyType=HASH \
    --billing-mode PAY_PER_REQUEST 2>/dev/null

aws dynamodb create-table \
    --table-name CNV-TrainingBase-GrayScott-Stop \
    --attribute-definitions AttributeName=rowId,AttributeType=S \
    --key-schema AttributeName=rowId,KeyType=HASH \
    --billing-mode PAY_PER_REQUEST 2>/dev/null

aws dynamodb create-table \
    --table-name CNV-TrainingBase-DNA \
    --attribute-definitions AttributeName=rowId,AttributeType=S \
    --key-schema AttributeName=rowId,KeyType=HASH \
    --billing-mode PAY_PER_REQUEST 2>/dev/null

echo "Creating Load Balancer..."
aws elb create-load-balancer \
    --load-balancer-name CNV-LoadBalancer \
    --listeners "Protocol=HTTP,LoadBalancerPort=80,InstanceProtocol=HTTP,InstancePort=8000" \
    --availability-zones us-east-1a

aws elb configure-health-check \
    --load-balancer-name CNV-LoadBalancer \
    --health-check Target=HTTP:8000/,Interval=30,UnhealthyThreshold=2,HealthyThreshold=2,Timeout=5

aws elb modify-load-balancer-attributes \
    --load-balancer-name CNV-LoadBalancer \
    --load-balancer-attributes '{"ConnectionSettings":{"IdleTimeout":300}}'

echo "Creating Launch Template..."
USER_DATA=$(cat << EOF | base64
#!/bin/bash
mkdir -p /etc/systemd/system/webserver.service.d
cat > /etc/systemd/system/webserver.service.d/env.conf << ENVEOF
[Service]
Environment="AWS_ACCESS_KEY_ID=$AWS_ACCESS_KEY_ID"
Environment="AWS_SECRET_ACCESS_KEY=$AWS_SECRET_ACCESS_KEY"
Environment="AWS_DEFAULT_REGION=$AWS_DEFAULT_REGION"
ENVEOF
systemctl daemon-reload
systemctl restart webserver
EOF
)

aws ec2 create-launch-template \
    --launch-template-name CNV-LaunchTemplate \
    --version-description "v1" \
    --launch-template-data "{
        \"ImageId\": \"$(cat image.id)\",
        \"InstanceType\": \"t3.micro\",
        \"KeyName\": \"$AWS_KEYPAIR_NAME\",
        \"SecurityGroupIds\": [\"$AWS_SECURITY_GROUP\"],
        \"Monitoring\": {\"Enabled\": true},
        \"UserData\": \"$USER_DATA\"
    }"

echo "Creating Auto Scaling Group..."
aws autoscaling create-auto-scaling-group \
    --auto-scaling-group-name CNV-AutoScalingGroup \
    --launch-template LaunchTemplateName=CNV-LaunchTemplate,Version=1 \
    --load-balancer-names CNV-LoadBalancer \
    --availability-zones us-east-1a \
    --health-check-type ELB \
    --health-check-grace-period 90 \
    --min-size 1 \
    --max-size 5 \
    --desired-capacity 1 \
    --default-cooldown 120

echo "Configuring Step Scaling policies..."

# Política de Scale Out
SCALEOUT_ARN=$(aws autoscaling put-scaling-policy \
    --auto-scaling-group-name CNV-AutoScalingGroup \
    --policy-name CNV-ScaleOut \
    --policy-type StepScaling \
    --adjustment-type ChangeInCapacity \
    --step-adjustments MetricIntervalLowerBound=0,ScalingAdjustment=1 \
    --query 'PolicyARN' --output text)

echo "ScaleOut policy ARN: $SCALEOUT_ARN"

# Política de Scale In
SCALEIN_ARN=$(aws autoscaling put-scaling-policy \
    --auto-scaling-group-name CNV-AutoScalingGroup \
    --policy-name CNV-ScaleIn \
    --policy-type StepScaling \
    --adjustment-type ChangeInCapacity \
    --step-adjustments MetricIntervalUpperBound=0,ScalingAdjustment=-1 \
    --query 'PolicyARN' --output text)

echo "ScaleIn policy ARN: $SCALEIN_ARN"

# Alarme de Scale Out — CPU > 70% durante 2 minuto
aws cloudwatch put-metric-alarm \
    --alarm-name CNV-CPU-High \
    --metric-name CPUUtilization \
    --namespace AWS/EC2 \
    --statistic Average \
    --period 60 \
    --evaluation-periods 2 \
    --threshold 70 \
    --comparison-operator GreaterThanThreshold \
    --dimensions Name=AutoScalingGroupName,Value=CNV-AutoScalingGroup \
    --alarm-actions $SCALEOUT_ARN

# Alarme de Scale In — CPU < 30% durante 3 minutos
aws cloudwatch put-metric-alarm \
    --alarm-name CNV-CPU-Low \
    --metric-name CPUUtilization \
    --namespace AWS/EC2 \
    --statistic Average \
    --period 60 \
    --evaluation-periods 3 \
    --threshold 30 \
    --comparison-operator LessThanThreshold \
    --dimensions Name=AutoScalingGroupName,Value=CNV-AutoScalingGroup \
    --alarm-actions $SCALEIN_ARN

echo "Deployment ready! Load Balancer DNS:"
aws elb describe-load-balancers \
    --load-balancer-name CNV-LoadBalancer \
    --query 'LoadBalancerDescriptions[0].DNSName' \
    --output text